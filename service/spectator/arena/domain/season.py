"""Сезонная карта компендиума (SP-5/T-39/T-40): долгие прогнозы на весь сезон.

Открытие фиксирует снапшот лестницы (владелец, CLI); вопросы — про финал
против старта: кто №1, кто вырастет, удержится ли сотня. Зачёт при закрытии —
автоматическим сравнением снапшотов, evidence на каждый ответ.
"""

import json

# Множители (кэфы) — консервативные: сезон длинный, доля угадавших неизвестна.
ODDS = {
	'champion_end': 3.0,
	'top5_hold': 2.5,
	'survivor_top100': 2.2,
	'pvp_growth': 3.2,
	'first_plus5': 4.0,
	'clan_level_up': 2.0,
	'crown_season': 3.5,
	'fav_top100': 1.8,
	'gini_move': 2.0,
	'newcomer_top5': 2.8,
}


def season_meta(snap, dash):
	"""Метаданные момента: снапшот-«чекпойнт» сезона. CLI пишет на открытии/закрытии."""
	from .ladder import build_ladder
	ladder = build_ladder((snap or {}).get('bots', []), (dash or {}).get('botStatus', {}), grade=None)
	rows = [{'id': r['id'], 'name': r['name'], 'score': r['score'], 'place': r['place']}
	        for r in ladder['rows'][:100]]
	return {
		'rows': rows,
		'gini': ((dash or {}).get('statusRace') or {}).get('gini'),
		'maxClanLevel': max((c.get('level') or 0 for c in (snap or {}).get('clans', [])), default=0),
		'crowns': [{'title': c.get('title'), 'id': c.get('id'), 'name': c.get('name')}
		           for c in (dash or {}).get('crowns', [])],
		'openDreams': ((dash or {}).get('bootEvents') or {}).get('dreams24'),
	}


def build_season_questions(store, snap, dash, season_open_meta, favorites):
	"""10+ долгих вопросов: старт-против-финала + три любимцевых."""
	by_id = {b['id']: b for b in (snap or {}).get('bots', [])}
	top5 = (season_open_meta.get('rows') or [])[:5]
	top5_names = [b['name'] for b in top5]
	questions = []

	def add(template_id, subject, text, options):
		questions.append({'template_id': template_id, 'subject': subject, 'text': text,
		                  'options': options, 'odds': ODDS[template_id]})

	if len(top5_names) >= 2:
		add('champion_end', None, 'Кто возглавит мир в конце сезона?',
		    top5_names[:4] + ['Никто из них'])
		add('pvp_growth', None,
		    'У кого из стартовой пятёрки рейтинг вырастет сильнее всех за сезон?',
		    top5_names[:4] + ['Никто из них'])
		add('top5_hold', None, 'Сколько из стартовой пятёрки останутся в топ-5 финала?',
		    ['0-1', '2', '3', '4-5'])
	add('survivor_top100', None, 'Сколько из стартовой сотни удержатся в топ-100 финала?',
	    ['До половины', 'Больше половины'])
	add('first_plus5', None, 'Появится ли в мире предмет +5 за сезон?', ['Да', 'Нет'])
	add('clan_level_up', None, 'Поднимется ли сильнейший клан ещё на уровень за сезон?',
	    ['Да', 'Нет'])
	add('gini_move', None, 'Разрыв статусов вырастет за сезон (джини выше старта)?', ['Да', 'Нет'])
	add('newcomer_top5', None, 'Ворвётся ли кто-то извне стартовой десятки в топ-5 финала?',
	    ['Да', 'Нет'])
	crowned = [c['name'] for c in (season_open_meta.get('crowns') or []) if c.get('title') == 'Champion']
	if crowned:
		add('crown_season', None, 'Кто будет Чемпионом в конце сезона?', crowned[:4] + ['Никто из них'])
	fav_bots = [by_id[f] for f in favorites if f in by_id][:3]
	for bot in fav_bots:
		add('fav_top100', bot['id'],
		    '%s закончит сезон в топ-100 мира?' % bot['name'], ['Да', 'Нет'])
	return questions


def resolve_season_card(card_questions, open_meta, close_meta, enchant_max):
	"""Зачёт одной карты: {correct, payout, evidence} на каждый вопрос.

	enchant_max — максимум заточки в мире на закрытии (dash.enchantHist).
	"""
	results, payout = [], 0
	open_rows = open_meta.get('rows') or []
	close_rows = close_meta.get('rows') or []
	open_top5 = {r['id'] for r in open_rows[:5]}
	close_top5 = {r['id'] for r in close_rows[:5]}
	close_top100 = {r['id'] for r in close_rows[:100]}
	final_champion = close_rows[0]['name'] if close_rows else None
	growth = {}
	for r in open_rows[:5]:
		final = next((f for f in close_rows if f['id'] == r['id']), None)
		growth[r['id']] = (final['score'] or 0) - (r['score'] or 0) if final else None
	best_growth = max(growth, key=lambda k: growth[k] if growth[k] is not None else -1e9)

	for q in card_questions:
		kind = q['template_id']
		opts = q.get('options') or []
		correct = None
		evidence = 'сезон не дал ответа'
		if kind == 'champion_end' and final_champion:
			correct = opts.index(final_champion) if final_champion in opts else len(opts) - 1
			evidence = 'финал: №1 — %s' % final_champion
		elif kind == 'top5_hold':
			held = len(open_top5 & close_top5)
			correct = {0: 0, 1: 0, 2: 1, 3: 2, 4: 3, 5: 3}[held]
			evidence = 'из стартовой пятёрки в финальном топ-5: %d' % held
		elif kind == 'survivor_top100':
			held = sum(1 for r in open_rows if r['id'] in close_top100)
			share = held / max(1, len(open_rows))
			correct = 1 if share > 0.5 else 0
			evidence = 'удержалось %d из %d стартовой сотни' % (held, len(open_rows))
		elif kind == 'pvp_growth':
			name = next((r['name'] for r in open_rows if r['id'] == best_growth), None)
			correct = opts.index(name) if name in opts else len(opts) - 1
			evidence = 'наибольший рост рейтинга: %s' % name
		elif kind == 'first_plus5':
			correct = 0 if (enchant_max or 0) >= 5 else 1
			evidence = 'максимальная заточка в мире: +%s' % (enchant_max or 0)
		elif kind == 'clan_level_up':
			correct = 0 if (close_meta.get('maxClanLevel') or 0) > (open_meta.get('maxClanLevel') or 0) else 1
			evidence = 'кланы: старт %s → финал %s' % (open_meta.get('maxClanLevel'), close_meta.get('maxClanLevel'))
		elif kind == 'gini_move':
			grew = (close_meta.get('gini') or 0) > (open_meta.get('gini') or 0)
			correct = 0 if grew else 1
			evidence = 'джини: %s → %s' % (open_meta.get('gini'), close_meta.get('gini'))
		elif kind == 'newcomer_top5':
			open_top10 = {r['id'] for r in open_rows[:10]}
			newcomers = [r['name'] for r in close_rows[:5] if r['id'] not in open_top10]
			correct = 0 if newcomers else 1
			evidence = 'новички в топ-5 финала: %s' % (', '.join(newcomers) if newcomers else 'никто')
		elif kind == 'crown_season':
			champ = next((c for c in (close_meta.get('crowns') or []) if c.get('title') == 'Champion'), None)
			name = champ['name'] if champ else None
			correct = opts.index(name) if name in opts else len(opts) - 1
			evidence = 'Чемпион финала: %s' % (name or 'никто')
		elif kind == 'fav_top100' and q.get('subject'):
			in_top = q['subject'] in close_top100
			correct = 0 if in_top else 1
			evidence = 'бот #%s %s топ-100 финала' % (q['subject'], 'в' if in_top else 'вне')
		if correct is None or q.get('chosen') is None or q['chosen'] != correct:
			pay = 0
		else:
			pay = int(round(q.get('odds') or 1))
			payout += pay
		results.append({'question_id': q['id'], 'correct': correct, 'payout': pay, 'evidence': evidence})
	return results, payout


def season_facts(open_meta, close_meta):
	"""Факт-лист для резюме сезона (LLM или деградация в список)."""
	lines = []
	champ = close_meta['rows'][0] if close_meta.get('rows') else None
	if champ:
		start = next((r['place'] for r in open_meta.get('rows', []) if r['id'] == champ['id']), None)
		lines.append('Чемпион финала: %s (на старте был %s-м).' % (champ['name'], start or 'вне топ-100'))
	lines.append('Кланы: уровень %s → %s.' % (open_meta.get('maxClanLevel'), close_meta.get('maxClanLevel')))
	lines.append('Джини статуса: %s → %s.' % (open_meta.get('gini'), close_meta.get('gini')))
	return lines


def parse_meta(raw):
	"""Снапшот-JSON сезона → dict (переживает битый JSON штатно)."""
	try:
		return json.loads(raw) if raw else {}
	except (TypeError, ValueError):
		return {}
