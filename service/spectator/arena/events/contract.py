"""Контракт SP-R2 v1: строки decisions-журнала → события ленты.

Правило (docs/spectator-testing.md §0): контракт проверяется на входе.
Битая строка не роняет ленту — уходит в rejects и считается эпизодом.
Единственное место, знающее формат журнала; всё выше работает с событием.
"""

CONTRACT_VERSION = 1

_REQUIRED = (
	('t', int), ('id', int), ('name', str), ('text', str),
)

ALLOWED_KINDS = {
	'to_zone', 'hunting', 'to_town', 'town', 'fishing', 'relocate',
	'craft', 'trade', 'quest', 'harvest', 'patrol',
}


def decision_to_event(row, boot):
	"""dict-строка журнала → событие контракта или (None, причина)."""
	if not isinstance(row, dict):
		return None, 'not-a-dict'
	for key, kind in _REQUIRED:
		if key not in row or not isinstance(row[key], kind):
			return None, 'missing ' + key
	kind = row.get('activity') or 'world'
	if not isinstance(kind, str):
		return None, 'bad activity'
	return {
		'v': CONTRACT_VERSION,
		't': row['t'],
		'sim': row.get('sim'),
		'subject': row['id'],
		'subjectName': row['name'],
		'kind': kind if kind in ALLOWED_KINDS else 'world',
		'zone': row.get('zone'),
		'text': row['text'],
		'boot': boot,
	}, None


def validate_batch(rows, boot):
	"""Пачка строк → (события, rejects). rejects — эпизоды для health-лога."""
	events, rejects = [], []
	for row in rows:
		event, reason = decision_to_event(row, boot)
		if event is None:
			rejects.append(reason)
		else:
			events.append(event)
	return events, rejects
