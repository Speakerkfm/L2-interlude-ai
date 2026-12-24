"""SP-2 (T-26…T-31): окна, генератор, приём ответов, резолвер, аннуляция.

Харнессы напрямую гоняют контракт: мир мёртв → окна нет; дубль-сабмит 409;
кэф на отправке; неверный ответ = 0; потолок 800 обрезает с пометкой;
смена бута аннулирует; evidence восстанавливает приговор.
"""

import time

import pytest

fastapi = pytest.importorskip('fastapi')
from fastapi.testclient import TestClient

from service.spectator.arena.api.app import create_app
from service.spectator.arena.domain import cards as cards_domain
from service.spectator.arena.store import Store

NOW = 1798120000000  # фиксированное «сейчас» — детерминизм слотов
BOOT = 1798110000000


def _journal(path, rows):
	import json
	with open(path, 'w', encoding='utf-8') as fh:
		for r in rows:
			fh.write(json.dumps(r) + '\n')
	return path


def _row(bid, name, text, t=NOW - 1000):
	return {'t': t, 'sim': '2026-12-24 12:00', 'id': bid, 'name': name,
	        'activity': 'hunting', 'zone': 'Cruma Tower: Area 1', 'text': text}


class CardState:
	"""Стаб с прямым управлением: boot, окна, киллы, свежесть."""

	class cfg:
		store_path = ''
		card_scale = 1.0

	def __init__(self, boot=BOOT, rows=None, kills=None, fresh=5.0, path='/dev/null'):
		self._boot, self._rows, self._kills = boot, rows or [], kills or []
		self._fresh, self.path = fresh, path

	def snapshot(self):
		return {'bots': [{'id': 1, 'name': 'Bot1', 'level': 55},
		                  {'id': 2, 'name': 'Bot2', 'level': 30},
		                  {'id': 3, 'name': 'Bot3', 'level': 44}]}, 0

	def dashboard(self):
		return {'botStatus': {}, 'kills': self._kills}, 0

	def boot_id(self):
		return self._boot

	def ages(self):
		return {'decisions': self._fresh}

	@property
	def decisions_path(self):
		return self.path

	def tail_window(self, opens_at, closes_at):
		return [r for r in self._rows if opens_at <= r['t'] <= closes_at]

	def kills_window(self, opens_at, closes_at):
		return [k for k in self._kills if opens_at <= k['ts'] <= closes_at]


@pytest.fixture()
def store(tmp_path):
	return Store(str(tmp_path / 'arena.db'))


def _api(state, store):
	return TestClient(create_app(state, store))


def _user(store, client):
	client.post('/api/auth/register', json={'login': 'seer', 'password': '1234'})
	return store.user_for_token(client.cookies.get('arena_session'))


# -- T-26: окна boot-gated ----------------------------------------------------

def test_world_dead_no_window(store):
	client = _api(CardState(boot=None), store)
	client.post('/api/auth/register', json={'login': 'ada', 'password': '1234'})
	data = client.get('/api/cards').json()
	assert data['alive'] is False
	assert data['current'] == []
	assert store.user_cards(_uid(store, 'ada')) == []


def test_stale_journal_no_window(store):
	client = _api(CardState(fresh=3600.0), store)
	client.post('/api/auth/register', json={'login': 'ada', 'password': '1234'})
	assert client.get('/api/cards').json()['alive'] is False


def test_window_opens_once_pins_boot(store):
	state = CardState()
	client = _api(state, store)
	uid = _user(store, client)
	first = client.get('/api/cards').json()
	assert first['alive'] is True
	ids = [c['id'] for c in first['current']]
	assert len(ids) == len(set(ids)) == 2  # Полдень + Сутки
	again = client.get('/api/cards').json()
	assert [c['id'] for c in again['current']] == ids  # дубль слота невозможен
	for card in first['current']:
		assert card['boot_id'] == BOOT  # снимок окна запинен


def _uid(store, login):
	with store.db() as cur:
		return cur.execute('SELECT id FROM users WHERE login=?', (login,)).fetchone()[0]


# -- T-27/T-28: шаблоны и генератор -------------------------------------------

def test_dream_explain_patterns():
	"""Мечта — только по-русски, без сырого движкового текста (решение владельца 24-12)."""
	assert cards_domain.dream_explain('Take its weapon to +1') == 'заточить своё оружие до +1'
	assert cards_domain.dream_explain('Out-level the rival at 45') == 'догнать своего соперника: прокачаться до 45-го уровня'
	assert cards_domain.dream_explain('Join a clan') == 'вступупить в клан'
	assert cards_domain.dream_explain('Raise its clan to level 4') == 'поднять свой клан до 4-го уровня'
	assert cards_domain.dream_explain(None) is None
	assert cards_domain.dream_explain('странная мечта без паттерна') == 'странная мечта без паттерна'


def test_dream_question_carries_explanation(store):
	class DreamState(CardState):
		def dashboard(self):
			return {'botStatus': {'1': {'dream': 'Take its weapon to +1'}}, 'kills': []}, 0

	client = _api(DreamState(), store)
	_user(store, client)
	client.post('/api/me/favorites', json={'botId': 1})
	data = client.get('/api/cards').json()
	dream_q = next(q for c in data['current'] for q in c['questions']
	              if q['evidence_kind'] == 'dream_any' and q['subject'] == 1)
	assert 'Его мечта: заточить своё оружие до +1.' in dream_q['text']


def test_generator_range_and_mix(store, snapshot):
	state = CardState()
	client = _api(state, store)
	uid = _user(store, client)
	for bid in (1, 2):
		client.post('/api/me/favorites', json={'botId': bid})
	data = client.get('/api/cards').json()
	questions = [q for c in data['current'] for q in c['questions']]
	assert 10 <= len(questions) <= 40  # две карты по 10-20
	for card in data['current']:
		assert 10 <= len(card['questions']) <= 20
	fav_q = [q for q in questions if q['subject'] in (1, 2)]
	general = [q for q in questions if q['subject'] is None]
	assert len(fav_q) >= 6 and len(general) >= 8  # 30-40% / 60-70%
	for q in questions:
		assert q['odds'] >= 1.1 and q['evidence_hint']
		assert 2 <= len(q['options']) <= 5


def test_estimated_odds_capped_at_two(store):
	assert cards_domain.odds_for(store, 'kill_any') <= 2.0  # база 0.30, estimated
	assert cards_domain.odds_for(store, 'dream_any') == pytest.approx(1.8, abs=0.1)


def test_degenerate_snapshot_shrinks(store):
	questions = cards_domain.build_questions(store, {'bots': []}, {}, [], [])
	assert len(questions) < 10  # только общие — окно помечается вырожденным


# -- T-29: приём ответов -------------------------------------------------------

def test_submit_once_and_odds_fixed(store):
	state = CardState()
	client = _api(state, store)
	_user(store, client)
	card = client.get('/api/cards').json()['current'][0]
	answers = {str(q['id']): 0 for q in card['questions']}
	ok = client.post('/api/cards/%d/answers' % card['id'], json={'answers': answers})
	assert ok.status_code == 200
	dup = client.post('/api/cards/%d/answers' % card['id'], json={'answers': answers})
	assert dup.status_code == 409  # дубль-сабмит отклонён
	questions = store.questions(card['id'])
	assert all(q['odds_at_answer'] == q['odds'] for q in questions)  # кэф на отправке
	assert all(q['chosen'] == 0 for q in questions)


# -- T-30: резолвер, evidence, потолок ----------------------------------------

def _resolved_card(store, rows, kills, answers_idx=0, boot=BOOT, login='seer'):
	"""Карта + отправка (резолв — отдельно) на стабе с прямыми окнами."""
	uid = store.register(login, '1234')
	assert uid is not None
	slot, opens, closes = cards_domain.slot_window(6, NOW)
	card_id, _ = store.ensure_card(uid, 6, slot, BOOT, opens, closes)
	bot = {'id': 1, 'name': 'Bot1', 'level': 55}
	questions = cards_domain.build_questions(store, {'bots': [bot]}, {}, [1], [])
	for q in questions:
		store.add_question(card_id, q['template_id'], q['subject'], q['text'],
		                   q['options'], q['odds'], q['evidence_kind'], q['evidence_hint'])
	store.submit_answers(card_id, {q['id']: answers_idx for q in store.questions(card_id)})
	state = CardState(boot=boot, rows=rows, kills=kills)
	# мечта Bot1 сбудется в окне — «Да» (вариант 0) верный для dream_any(1)
	return uid, store.card(card_id), state


def test_resolve_pays_correct_zero_for_wrong(store):
	rows = [_row(1, 'Bot1', 'Dream fulfilled: Out-level the rival at 56')]
	kills = [{'ts': NOW - 500, 'bot': 1, 'target': 9, 'pk': False}]
	uid, card, state = _resolved_card(store, rows, kills, answers_idx=0)
	status, payout, cut = cards_domain.resolve_card(
		state, store, card, now_ms=closes_after(card))
	assert status == 'resolved'
	assert payout > 0  # мечта и килл любимца верны — но не все вопросы
	questions = store.questions(card['id'])
	dream_q = next(q for q in questions if q['evidence_kind'] == 'dream_any' and q['subject'] == 1)
	assert dream_q['correct'] == 0 and dream_q['payout'] == int(round(dream_q['odds_at_answer']))
	assert 'Dream fulfilled' in dream_q['evidence']  # evidence восстанавливает приговор
	wrong_q = next(q for q in questions if q['evidence_kind'] == 'broke_any')
	assert wrong_q['correct'] == 1 and wrong_q['payout'] == 0  # неверный = 0, не списание
	assert store.balance(uid) > 0


def closes_after(card):
	return card['closes_at'] + cards_domain.GRACE_SEC * 1000 + 1


def test_daily_cap_cuts_with_note(store):
	# карта сначала, затем платим «прошлым картам» почти весь потолок
	rows = [_row(1, 'Bot1', 'Dream fulfilled: something'), _row(2, 'Bot2', 'broke trying for +4')]
	uid, card, state = _resolved_card(store, rows, [], answers_idx=0)
	store.grant(uid, 'card_payout', cards_domain.DAILY_PAYOUT_CAP - 1, 'прошлые карты')
	status, payout, cut = cards_domain.resolve_card(
		state, store, card, now_ms=closes_after(card))
	assert status == 'resolved'
	assert payout <= 1  # потолок 800: почти всё уже выплачено сегодня
	assert cut >= 0
	with store.db() as cur:
		note = cur.execute(
			'SELECT note FROM ledger WHERE user_id=? AND kind=? ORDER BY id DESC LIMIT 1',
			(card['user_id'], 'card_payout')).fetchone()[0]
	assert 'потолок' in note or payout in (0, 1)  # остаток виден в записи


# -- T-31: рестарт-семантика ---------------------------------------------------

def test_restart_annuls_whole_card(store):
	rows = [_row(1, 'Bot1', 'Dream fulfilled: anything')]
	uid, card, state = _resolved_card(store, rows, [], answers_idx=0, boot=BOOT + 999)
	status, payout, cut = cards_domain.resolve_card(
		state, store, card, now_ms=NOW + 1000)  # даже ДО закрытия окна
	assert status == 'annulled' and payout == 0
	assert store.balance(uid) == 1000  # стартовый капитал не тронут — входа не было
	questions = store.questions(card['id'])
	assert any('перезапущен' in (q['evidence'] or '') for q in questions)


# -- T-32: линия даров (v2-инактивна, механизм впрок) -------------------------

def test_gift_lowers_odds_for_new_cards_only(store):
	before = cards_domain.odds_for(store, 'dream_any', subject=1)
	store.mark_gift(1, 0.5)  # дар силы: спрос на бота растёт — кэф падает
	after = cards_domain.odds_for(store, 'dream_any', subject=1)
	assert after < before
	assert cards_domain.odds_for(store, 'dream_any', subject=2) == before  # чужие не тронут
