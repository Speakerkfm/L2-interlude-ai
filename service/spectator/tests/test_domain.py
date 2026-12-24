"""L0: домен — грейды, лестница, досье. Чистые функции, корпус + golden БД."""

from service.spectator.arena.domain import grades, ladder, dossier
from service.spectator.arena.readers import db as db_reader


def test_grade_bands():
	assert grades.grade_of(25) == 'D'
	assert grades.grade_of(44) == 'C'
	assert grades.grade_of(51) == 'C'
	assert grades.grade_of(52) == 'B'
	assert grades.grade_of(71) == 'A'
	assert grades.grade_of(80) == 'S'
	assert grades.grade_of(15) is None


def test_ladder_places_and_grades(snapshot, dashboard):
	result = ladder.build_ladder(snapshot['bots'], dashboard['botStatus'])
	assert result['n'] == 80
	by_grade = {}
	for row in result['rows']:
		by_grade.setdefault(row['grade'], []).append(row['place'])
	assert all(ps == sorted(ps) for ps in by_grade.values())  # места в грейде подряд
	assert sum(result['grades'].values()) == 80  # корпус без безгрейдовых


def test_ladder_filter_and_sort(snapshot, dashboard):
	b_only = ladder.build_ladder(snapshot['bots'], dashboard['botStatus'], grade='B', sort='adena')
	assert b_only['n'] > 0
	assert all(r['grade'] == 'B' for r in b_only['rows'])
	adena = [r['adena'] for r in b_only['rows']]
	assert adena == sorted(adena, reverse=True)


def test_ladder_all_is_world_places(snapshot, dashboard):
	"""«Общий» (grade=None): место = позиция в мире, уникальная по всей лестнице."""
	all_rows = ladder.build_ladder(snapshot['bots'], dashboard['botStatus'], grade=None)
	assert all_rows['n'] == 80
	assert [r['place'] for r in all_rows['rows']] == list(range(1, 81))


def test_ladder_grade_places_consecutive(snapshot, dashboard):
	"""Грейд-режим: места подряд внутри своей весовой категории."""
	b = ladder.build_ladder(snapshot['bots'], dashboard['botStatus'], grade='B')
	assert [r['place'] for r in b['rows']] == list(range(1, b['n'] + 1))


def test_dossier_sections(snapshot, dashboard, fake_conn, golden):
	bot = next(b for b in snapshot['bots'] if b['id'] in {int(k) for k in golden['chars']})
	char = db_reader.fetch_char(fake_conn, bot['id'])
	items = db_reader.fetch_items(fake_conn, char['charId'])
	clans_map = {c['id']: c for c in snapshot['clans']}
	d = dossier.build_dossier(bot, dashboard['botStatus'].get(str(bot['id'])), char, items, clans_map)
	assert d['id'] == bot['id'] and d['traits'] == bot['traits']
	assert d['status']['rank'] is not None
	assert d['gear']['paperdoll'] or d['inventory']  # golden несёт предметы
	assert char['pvpKills'] == d['combat']['pvpKills']


def test_dossier_degrades_without_db(snapshot, dashboard):
	bot = snapshot['bots'][0]
	d = dossier.build_dossier(bot, dashboard['botStatus'].get(str(bot['id'])), None, None, {})
	assert d['combat']['pvpKills'] is None and d['clan'] is None
	assert d['status'] is not None  # базовые секции живы без БД
