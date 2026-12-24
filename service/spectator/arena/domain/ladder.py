"""Лестница мира: место в грейде + № в мире, сортировки по ключевым метрикам.

Вход: боты снапшота + botStatus из dashboard (rank/score/delta/title/arch/dream).
Чистые функции поверх прочитанных структур — паттерн M-серий.
"""

from .grades import grade_counts, grade_of, GRADE_ORDER

SORTS = ('score', 'delta', 'level', 'adena')


def build_ladder(bots, status_map, grade=None, sort='score'):
	"""{n, grades, rows}: rows — грейд-фильтрованные, отсортированные, с местами."""
	rows = []
	for bot in bots:
		bid = bot.get('id')
		st = status_map.get(str(bid), {}) if status_map else {}
		g = grade_of(bot.get('level', 0))
		if grade is not None and g != grade:
			continue
		rows.append({
			'id': bid,
			'name': bot.get('name'),
			'level': bot.get('level', 0),
			'grade': g,
			'rank': st.get('rank'),
			'score': st.get('score'),
			'delta': st.get('delta', 0),
			'title': st.get('title'),
			'arch': st.get('arch'),
			'dream': st.get('dream'),
			'adena': bot.get('adena', 0),
			'gearTier': bot.get('gearTier', 0),
			'hot': bot.get('hot', False),
			'zone': bot.get('zone'),
		})
	key = sort if sort in SORTS else 'score'
	rows.sort(key=lambda r: (-(r.get(key) or 0), r.get('id') or 0))
	if grade is None:
		# «Общий»: место = позиция в мире
		for i, row in enumerate(rows, 1):
			row['place'] = i
	else:
		place_in_grade = {}
		for row in rows:
			g = row['grade'] or '-'
			place_in_grade[g] = place_in_grade.get(g, 0) + 1
			row['place'] = place_in_grade[g]
	return {
		'n': len(rows),
		'sort': key,
		'grades': grade_counts(bots),  # чипы всегда видят все грейды
		'rows': rows,
	}
