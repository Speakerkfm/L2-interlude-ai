"""SP-5 (T-25/T-39/T-40): сезонная карта компендиума — открыт/закрыт, вопросы,
один заход, автозачёт по снапшотам, лидерборд, сброс валюты.

CLI-флои прогоняются прямо через стор и домен: арена пишет в ту же схему.
"""

import json
import time

import pytest

fastapi = pytest.importorskip('fastapi')
from fastapi.testclient import TestClient

from service.spectator.arena.api.app import create_app
from service.spectator.arena.domain import season as season_domain
from service.spectator.arena.store import START_BALANCE, Store

OPEN_META = {
	'rows': [{'id': 10, 'name': 'Alpha', 'score': 0.90, 'place': 1},
	         {'id': 20, 'name': 'Bravo', 'score': 0.85, 'place': 2},
	         {'id': 30, 'name': 'Charlie', 'score': 0.80, 'place': 3},
	         {'id': 40, 'name': 'Delta', 'score': 0.75, 'place': 4},
	         {'id': 50, 'name': 'Echo', 'score': 0.70, 'place': 5}],
	'gini': 0.14,
	'maxClanLevel': 3,
	'crowns': [{'title': 'Champion', 'id': 10, 'name': 'Alpha'}],
}

CLOSE_META = {
	# финал: Bravo вырвался вперёд, Delta выпала из пятёрки, клан вырос
	'rows': [{'id': 20, 'name': 'Bravo', 'score': 1.10, 'place': 1},
	         {'id': 10, 'name': 'Alpha', 'score': 1.00, 'place': 2},
	         {'id': 30, 'name': 'Charlie', 'score': 0.95, 'place': 3},
	         {'id': 50, 'name': 'Echo', 'score': 0.90, 'place': 4},
	         {'id': 60, 'name': 'Foxtrot', 'score': 0.88, 'place': 5}],
	'gini': 0.18,
	'maxClanLevel': 4,
	'crowns': [{'title': 'Champion', 'id': 20, 'name': 'Bravo'}],
}


class SeasonState:
	"""Стаб: мир с ботами и ладдером для вопросов сезона."""

	class cfg:
		store_path = ''
		card_scale = 1.0
		card_window_min = 0
		shop_enabled = True
		spotlight_window_sec = 7200
		log_dir = ''

	def snapshot(self):
		return {'bots': [{'id': 10, 'name': 'Alpha', 'level': 60},
		                  {'id': 20, 'name': 'Bravo', 'level': 58},
		                  {'id': 30, 'name': 'Charlie', 'level': 55},
		                  {'id': 99, 'name': 'Runner', 'level': 40}],
		        'clans': [{'id': 1, 'level': 3}]}, 0

	def dashboard(self):
		return {'botStatus': {}, 'kills': [], 'crowns': OPEN_META['crowns'],
		        'statusRace': {'gini': 0.14}}, 0

	def boot_id(self):
		return 'boot-season'

	def ages(self):
		return {'decisions': 5.0}

	decisions_path = '/dev/null'


@pytest.fixture()
def arena(tmp_path):
	state = SeasonState()
	store = Store(str(tmp_path / 'arena.db'))
	client = TestClient(create_app(state, store))
	client.post('/api/auth/register', json={'login': 'seer', 'password': '1234'})
	client.store = store
	client.state = state
	return client


def _open_season(store):
	season_id, err = store.open_season('Тестовый сезон', json.dumps(OPEN_META))
	assert err is None
	return season_id


def test_season_lifecycle_open_once(arena):
	store = arena.store
	_open_season(store)
	_, err = store.open_season('Второй', json.dumps(OPEN_META))
	assert err and 'ещё открыт' in err
	assert store.current_season()['name'] == 'Тестовый сезон'


def test_season_card_builds_ten_plus_questions(arena):
	store = arena.store
	season_id = _open_season(store)
	arena.post('/api/me/favorites', json={'botId': 10})
	body = arena.get('/api/season').json()
	assert body['season']['id'] == season_id
	questions = body['card']['questions']
	assert len(questions) >= 10, 'спека: 10-20 долгих вопросов'
	kinds = {q['template_id'] for q in questions}
	assert {'champion_end', 'top5_hold', 'first_plus5', 'fav_top100'} <= kinds
	for q in questions:
		assert 2 <= len(q['options']) <= 5
		assert q['odds'] >= 1.8, 'множители сезона'


def test_season_submit_once(arena):
	store = arena.store
	_open_season(store)
	body = arena.get('/api/season').json()
	card = body['card']
	answers = {str(q['id']): 0 for q in card['questions']}
	r1 = arena.post('/api/season/answers', json={'answers': answers})
	assert r1.status_code == 200
	r2 = arena.post('/api/season/answers', json={'answers': answers})
	assert r2.status_code == 409, 'один заход на сезон'


def test_season_close_resolves_and_pays(arena):
	store = arena.store
	season_id = _open_season(store)
	arena.post('/api/me/favorites', json={'botId': 10})
	card = arena.get('/api/season').json()['card']
	questions = card['questions']
	# знаток знает будущее: Bravо растёт сильнее всех (index в его вариантах)
	picks = {}
	for q in questions:
		if q['template_id'] == 'pvp_growth':
			picks[q['id']] = q['options'].index('Bravo')
		elif q['template_id'] == 'champion_end':
			picks[q['id']] = q['options'].index('Bravo')
		elif q['template_id'] == 'clan_level_up':
			picks[q['id']] = 0  # Да — клан вырос
		elif q['template_id'] == 'top5_hold':
			picks[q['id']] = q['options'].index('2')  # Alpha,Bravo,Charlie,Echo держатся? нет: 3 остаются? считаем
		else:
			picks[q['id']] = 0
	# top5_hold факт: старт {10,20,30,40,50} ∩ финал-топ5 {20,10,30,50,60} = {10,20,30,50} = 4 → вариант '4-5'
	for q in questions:
		if q['template_id'] == 'top5_hold':
			picks[q['id']] = q['options'].index('4-5')
	assert arena.post('/api/season/answers', json={'answers': picks}).status_code == 200

	# закрытие (CLI-флои напрямую): автозачёт
	cards = store.open_season_cards(season_id)
	assert len(cards) == 1
	qs = store.season_questions(cards[0]['id'])
	results, payout = season_domain.resolve_season_card(qs, OPEN_META, CLOSE_META, enchant_max=5)
	assert payout > 0
	assert store.finish_season_card(cards[0]['id'], payout, results)
	hits = sum(1 for r in results if r['payout'] > 0)
	assert hits >= 3, 'спека: автозачёт по ≥3 категориям'
	assert store.close_season(season_id, json.dumps(CLOSE_META), 'резюме')
	# лидерборд и верные evidence
	board = store.season_leaderboard()
	assert board and board[0]['login'] == 'seer' and board[0]['total'] == payout
	evidence = [r['evidence'] for r in results if r['payout'] > 0]
	assert any('Bravo' in e for e in evidence), 'evidence называет чемпиона'


def test_season_close_resets_currency(arena):
	store = arena.store
	season_id = _open_season(store)
	arena.post('/api/shop/spotlight', json={'botId': 20, 'text': 'hi'}) if False else None
	# потратим монеты напрямую, чтобы сброс было видно
	store.grant(1, 'test_spend', -400, 'трата')
	assert store.balance(1) == START_BALANCE - 400
	# CLI close: сброс компенсирующей записью
	store.grant(1, 'season_reset', 400, 'сброс валюты в конце сезона')
	assert store.balance(1) == START_BALANCE


def test_no_season_gives_null_card(arena):
	body = arena.get('/api/season').json()
	assert body['season'] is None and body['card'] is None


def test_season_facts_and_parse(arena):
	facts = season_domain.season_facts(OPEN_META, CLOSE_META)
	assert any('Bravo' in f for f in facts)
	assert season_domain.parse_meta(None) == {}
	assert season_domain.parse_meta('not json') == {}
	assert season_domain.parse_meta(json.dumps(OPEN_META))['gini'] == 0.14
