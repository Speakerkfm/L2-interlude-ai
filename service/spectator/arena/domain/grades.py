"""Грейды лестницы — движковые полосы уровней (LP_LEVEL_GRADES).

D 20-39 · C 40-51 · B 52-60 · A 61-75 · S 76+. Ниже 20 — без грейда.
"""

GRADE_BANDS = (
	('S', 76, 999),
	('A', 61, 75),
	('B', 52, 60),
	('C', 40, 51),
	('D', 20, 39),
)

GRADE_ORDER = ('S', 'A', 'B', 'C', 'D')


def grade_of(level):
	"""Грейд по уровню; None — мир ещё не дорос до лестницы."""
	for name, low, high in GRADE_BANDS:
		if low <= level <= high:
			return name
	return None


def grade_counts(bots):
	"""{грейд: число ботов} по порядку S→D (безгрейдовые не считаются)."""
	counts = {name: 0 for name in GRADE_ORDER}
	for bot in bots:
		grade = grade_of(bot.get('level', 0))
		if grade is not None:
			counts[grade] += 1
	return counts
