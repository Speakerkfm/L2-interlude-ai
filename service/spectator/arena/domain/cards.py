"""Карты предсказаний (SP-2): окна, шаблоны, генератор, резолвер.

Правила владельца (docs/backlog-spectator.md, решения №4-№6):
- карта бесплатна, неверный ответ = 0, ничего не списывается;
- кэф фиксируется на момент отправки (odds_at_answer), новые карты после
  дара силы несут сниженный кэф — начатые держат старый;
- окна boot-gated: мир мёртв — карты не открываются; рестарт внутри
  окна аннулирует карту целиком (входа не было — возвращать нечего);
- суточный потолок выплат 800, остаток виден в ledger-записи;
- кэф консервативный (не выше x2), пока доля шаблона estimated (N<20).
"""

import re
import time

DAILY_PAYOUT_CAP = 800  # константа владельца
CADENCES = {2: 'Молния', 6: 'Полдень', 12: 'Закат', 24: 'Сутки'}
DEFAULT_USER_CADENCES = (6, 24)
ESTIMATED_MIN_OBSERVATIONS = 20
FRESHNESS_SEC = 600  # decisions старше 10 минут = мир не живой
GRACE_SEC = 600  # лаг артефактов: резолв не раньше закрытия + 10 мин

# холодный старт: наблюдаемая эвристика (помечена estimated, WBS T-27)
BASE_ESTIMATES = {
	'dream_any': 0.55, 'kill_any': 0.30, 'broke_any': 0.85,
	'clan_level': 0.25, 'scroll_any': 0.70, 'dream_count': 0.30,
	'first_dream': 0.30, 'top_killer': 0.30,
}


def slot_window(cadence_hours, now_ms, scale=1.0):
	"""Границы окна: слот = now // длительность. scale — ускорение стендовых
	приёмок (прод 1.0)."""
	window_ms = int(cadence_hours * 3600 * 1000 / scale)
	slot = now_ms // window_ms
	return slot, slot * window_ms, (slot + 1) * window_ms
def effective_scale(cfg, cadence_hours):
	"""Отладочный режим (ARENA_CARD_WINDOW_MIN>0): каждое окно длится ровно
	столько минут — обе карты зрителя тикают десятичинутками. Прод: 0."""
	window_min = getattr(cfg, 'card_window_min', 0)
	if window_min > 0:
		return cadence_hours * 60.0 / window_min
	return getattr(cfg, 'card_scale', 1.0)


def world_alive(state, now=None):
	"""(alive, reason): бут есть и журнал свежий — мир жив."""
	boot = state.boot_id()
	if boot is None:
		return False, 'нет журнала решений'
	age = state.ages().get('decisions')
	if age is None or age > FRESHNESS_SEC:
		return False, 'журнал несвежий'
	return True, 'ok'


def odds_for(store, template_id, subject=None):
	"""Кэф вопроса: доля шаблона (наблюдаемая или estimated), консервативно.
	Линия даров (T-32): предмет повышенного спроса платит меньше."""
	hits, total = store.base_rate(template_id)
	if total >= ESTIMATED_MIN_OBSERVATIONS:
		share = max(0.05, hits / total)
		odds = min(1.0 / share, 6.0)
	else:
		share = BASE_ESTIMATES.get(template_id, 0.5)
		odds = min(1.0 / share, 2.0)  # estimated: не выше x2
	if subject is not None:
		force = store.gift_force(subject)
		odds *= max(0.5, 1.0 - force)  # v2: дар силы занижает кэф
	return round(max(1.1, odds), 1)


def dream_explain(d):
	"""Мечта движка — только по-русски (решение владельца 24-12: «raw — перевод»
	убран из всех поверхностей). Четыре паттерна StatusDream покрывают всё
	множество мечт движка; без паттерна строка остаётся как есть."""
	if not d:
		return None
	m = re.match(r'^Take its weapon to \+(\d+)$', d)
	if m:
		return 'заточить своё оружие до +%s' % m.group(1)
	if re.match(r'^Join a clan$', d):
		return 'вступупить в клан'
	m = re.match(r'^Raise its clan to level (\d+)$', d)
	if m:
		return 'поднять свой клан до %s-го уровня' % m.group(1)
	m = re.match(r'^Out-level the rival at (\d+)$', d)
	if m:
		return 'догнать своего соперника: прокачаться до %s-го уровня' % m.group(1)
	return d


def build_questions(store, snap, dash, favorites, journal_rows):
	"""10-20 вопросов на старте окна: 60-70% общих + 30-40% про любимцев.
	Каждый несёт кэф и evidence_hint. Пустой список = окно пропускается."""
	bots = snap.get('bots', []) if snap else []
	by_id = {b['id']: b for b in bots}
	status_map = (dash or {}).get('botStatus', {})
	questions = []

	def add(template_id, subject, text, options, kind, hint):
		questions.append({
			'template_id': template_id, 'subject': subject, 'text': text,
			'options': options, 'odds': odds_for(store, template_id, subject),
			'evidence_kind': kind, 'evidence_hint': hint,
		})

	# -- любимцевые (30-40%) --------------------------------------------------
	fav_bots = [by_id[f] for f in favorites if f in by_id]
	for bot in fav_bots:
		dream = dream_explain(status_map.get(str(bot['id']), {}).get('dream'))
		dream_note = ' Его мечта: %s.' % dream if dream else ''
		add('dream_any', bot['id'],
		    'Сбудется ли мечта %s в этом окне?%s' % (bot['name'], dream_note),
		    ['Да', 'Нет'], 'dream_any',
		    'запись «Dream fulfilled» у %s в журнале решений' % bot['name'])
		add('kill_any', bot['id'],
		    'Убьёт ли %s хотя бы одного бота в этом окне?' % bot['name'],
		    ['Да', 'Нет'], 'kill_any',
		    'килл с killer=%s в ленте смертей' % bot['name'])
	if len(fav_bots) >= 2:
		names = [b['name'] for b in fav_bots]
		add('first_dream', None,
		    'Кто из любимцев первым исполнит мечту в этом окне?',
		    names + ['Никто'], 'first_dream',
		    'первая запись «Dream fulfilled» среди любимцев')

	# -- общие (60-70%) --------------------------------------------------------
	add('broke_any', None,
	    'Сломает ли кто-нибудь в мире предмет при заточке в этом окне?',
	    ['Да', 'Нет'], 'broke_any', 'запись «broke trying» в журнале')
	add('clan_level', None,
	    'Поднимется ли какой-нибудь клан на уровень выше в этом окне?',
	    ['Да', 'Нет'], 'clan_level', 'запись «is now level» в журнале')
	add('scroll_any', None,
	    'Купит ли кто-нибудь свитки заточки в этом окне?',
	    ['Да', 'Нет'], 'scroll_any', 'запись «Bought N enchant scrolls»')
	add('dream_count', None,
	    'Сколько мечт сбудется в мире за это окно?',
	    ['До 100', '100-400', '401-1000', 'Больше 1000'], 'dream_count',
	    'число записей «Dream fulfilled» за окно')

	# топ-киллеры прошлого хвоста → «кто убьёт больше всех»
	kills = (dash or {}).get('kills', [])[-500:]
	counts = {}
	for k in kills:
		counts[k.get('bot')] = counts.get(k.get('bot'), 0) + 1
	top_ids = [bid for bid, _ in sorted(counts.items(), key=lambda kv: -kv[1])[:4]]
	names = [by_id[bid]['name'] for bid in top_ids if bid in by_id]
	if len(names) >= 2:
		add('top_killer', None,
		    'Кто из этих ботов убьёт больше всех за окно?',
		    names + ['Никто из них'], 'top_killer',
		    'максимум киллов среди: %s' % ', '.join(names))

	# добор до нижней границы: мечты заметных ботов (журнал, затем снимок)
	exclude = {b['id'] for b in fav_bots}
	pool = _active_bots(journal_rows, by_id, exclude)
	if len(pool) < 4:
		seen = {b['id'] for b in pool}
		for bot in sorted(bots, key=lambda b: -b.get('level', 0)):
			if bot['id'] not in exclude and bot['id'] not in seen:
				pool.append(bot)
				seen.add(bot['id'])
			if len(pool) >= 4:
				break
	for bot in pool:
		if len(questions) >= 14:
			break
		dream = dream_explain(status_map.get(str(bot['id']), {}).get('dream'))
		dream_note = ' Его мечта: %s.' % dream if dream else ''
		add('dream_any', bot['id'],
		    'Сбудется ли мечта %s в этом окне?%s' % (bot['name'], dream_note),
		    ['Да', 'Нет'], 'dream_any',
		    'запись «Dream fulfilled» у %s' % bot['name'])
	return questions


def _active_bots(rows, by_id, exclude):
	"""Боты, светившиеся в журнале за окно, — живые субъекты вопросов."""
	seen = []
	for row in rows:
		bid = row.get('id')
		if bid in by_id and bid not in exclude and bid not in seen:
			seen.append(bid)
	return [by_id[bid] for bid in seen[:4]]


def resolve_card(state, store, card, now_ms=None, scale=1.0):
	"""Резолв карты: аннуляция при смене бута, иначе зачёт по журналу.
	Возвращает (status, payout, cap_cut). Выплаты — только на отправленные."""
	now_ms = now_ms or int(time.time() * 1000)
	# рестарт мира: аннулируем немедленно, не дожидаясь grace — правда окна умерла
	if state.boot_id() != card['boot_id']:
		annul = [{'question_id': q['id'], 'correct': None, 'payout': 0,
		          'evidence': 'мир перезапущен до закрытия окна — карта аннулирована',
		          'template_id': q['template_id'], 'hit': 0}
		         for q in store.questions(card['id']) if q['chosen'] is not None]
		store.finish_card(card['id'], 'annulled', 0, annul)
		return 'annulled', 0, 0
	grace_ms = int(GRACE_SEC * 1000 / scale)
	if now_ms < card['closes_at'] + max(grace_ms, 5000):
		return None, 0, 0  # окно ещё живо или лаг артефактов не прошёл

	rows = state.tail_window(card['opens_at'], card['closes_at'])
	kills = state.kills_window(card['opens_at'], card['closes_at'])
	dreams = [r for r in rows if 'Dream fulfilled' in r.get('text', '')]
	results, payout = [], 0
	for q in store.questions(card['id']):
		correct, evidence = _resolve_question(q, rows, kills, dreams)
		hit = q['chosen'] is not None and correct is not None and q['chosen'] == correct
		qpay = int(round(q['odds_at_answer'])) if hit else 0
		if q['chosen'] is None:
			qpay, evidence = 0, 'ответ не дан — 0, ничего не списано'
		payout += qpay
		results.append({'question_id': q['id'], 'correct': correct, 'payout': qpay,
		                'evidence': evidence, 'template_id': q['template_id'], 'hit': int(hit)})
	allowed = DAILY_PAYOUT_CAP - store.today_payouts(card['user_id'])
	cap_cut = max(0, payout - max(0, allowed))
	payout = max(0, min(payout, allowed))
	store.finish_card(card['id'], 'resolved', payout, results, cap_cut)
	return 'resolved', payout, cap_cut


def _resolve_question(q, rows, kills, dreams):
	kind = q['evidence_kind']
	proof = lambda r: 'журнал: «%s» — %s' % (r.get('text', '')[:80], r.get('name', '?'))
	if kind == 'dream_any':
		for r in dreams:
			if r.get('id') == q['subject']:
				return 0, proof(r)  # «Да»
		return 1, 'мечта не сбылась за окно'
	if kind == 'kill_any':
		for k in kills:
			if k.get('bot') == q['subject']:
				return 0, 'лента смертей: килл %s в окне' % k.get('bot')
		return 1, 'киллов нет за окно'
	if kind == 'broke_any':
		for r in rows:
			if 'broke' in r.get('text', ''):
				return 0, proof(r)
		return 1, 'никто не сломал предмет'
	if kind == 'clan_level':
		for r in rows:
			if 'is now level' in r.get('text', ''):
				return 0, proof(r)
		return 1, 'клановых левелапов нет'
	if kind == 'scroll_any':
		for r in rows:
			if 'scrolls' in r.get('text', '') and 'Bought' in r.get('text', ''):
				return 0, proof(r)
		return 1, 'покупок свитков нет'
	if kind == 'dream_count':
		n = len(dreams)
		idx = 0 if n < 100 else 1 if n <= 400 else 2 if n <= 1000 else 3
		return idx, 'за окно сбылось мечт: %d' % n
	if kind == 'first_dream':
		option_names = q['options']
		for r in dreams:
			if r.get('name') in option_names:
				return option_names.index(r['name']), proof(r)
		return len(option_names) - 1, 'никто из любимцев не исполнил мечту'
	if kind == 'top_killer':
		option_names = q['options'][:-1]  # без «Никто из них»
		counts = {}
		for k in kills:
			name = None
			for r in rows:
				if r.get('id') == k.get('bot'):
					name = r.get('name')
					break
			if name in option_names:
				counts[name] = counts.get(name, 0) + 1
		if counts:
			best = max(counts.items(), key=lambda kv: kv[1])
			return option_names.index(best[0]), 'киллов за окно: %s — %d' % best
		return len(q['options']) - 1, 'никто из них не убил за окно'
	return None, 'неизвестный тип вопроса'
