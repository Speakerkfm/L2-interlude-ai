"""Досье бота: снапшот + статус + БД → 10 секций одним пейлоадом.

Ничего не выдумываем: каждое поле — из прочитанных источников, дыры = null.
БД недоступна — секции персонажа/снаряжения деградируют в null (health видит).
"""

from .grades import grade_of


def build_dossier(bot, status, char, items, clans_map):
	"""bot — строка снапшота, status — botStatus[id], char/items — из БД или None."""
	status = status or {}
	char = char or {}
	clan = clans_map.get(char.get('clanId')) if clans_map and char.get('clanId') else None
	paperdoll = [i for i in (items or []) if i.get('loc') == 'PAPERDOLL']
	inventory = [i for i in (items or []) if i.get('loc') != 'PAPERDOLL']
	return {
		'id': bot.get('id'),
		'name': bot.get('name'),
		'identity': {
			'race': bot.get('race'), 'classId': bot.get('classId'),
			'level': bot.get('level'), 'grade': grade_of(bot.get('level', 0)),
			'region': bot.get('region'), 'zone': bot.get('zone'),
			'activity': bot.get('activity'), 'phase': bot.get('phase'),
			'hot': bot.get('hot'), 'goal': bot.get('goal'),
			'town': bot.get('town'),
		},
		'status': {
			'rank': status.get('rank'), 'score': status.get('score'),
			'delta': status.get('delta'), 'ahead': status.get('ahead'),
			'rivals': status.get('rivals'), 'title': status.get('title'),
		},
		'archetype': status.get('arch'),
		'dream': status.get('dream'),
		'traits': bot.get('traits'),
		'economy': {
			'adena': bot.get('adena'), 'adenaEarned': bot.get('adenaEarned'),
			'itemsWorth': bot.get('itemsWorth'), 'incomeRate': bot.get('incomeRate'),
			'saving': bot.get('saving'), 'savingGap': bot.get('savingGap'),
		},
		'combat': {
			'kills': bot.get('kills'), 'deaths': bot.get('deaths'),
			'escapes': bot.get('escapes'),
			'pvpKills': char.get('pvpKills'), 'pkKills': char.get('pkKills'),
			'online': char.get('online'),
		},
		'gear': {
			'tier': bot.get('gearTier'), 'grade': bot.get('gearGrade'),
			'level': bot.get('gearLevel'), 'paperdoll': paperdoll,
		},
		'inventory': inventory,
		'party': {'id': bot.get('party'), 'partners': bot.get('partners')},
		'clan': {'id': clan['id'], 'name': clan['name'], 'level': clan['level'],
		         'treasury': clan['treasury'], 'ambition': clan.get('ambition')}
		if clan else None,
	}
