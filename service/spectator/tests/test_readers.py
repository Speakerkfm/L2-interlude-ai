"""L1: читатели на корпусе — срезы живых артефактов, включая битую запись."""

import json
import os
import time

from service.spectator.arena.readers import decisions as rd
from service.spectator.arena.readers.snapshot import StableJsonReader


def test_snapshot_corpus(snapshot):
	assert len(snapshot['bots']) == 80
	assert len(snapshot['clans']) == 15
	assert all('treasury' in c for c in snapshot['clans'])


def test_dashboard_corpus(dashboard):
	assert len(dashboard['botStatus']) == 80
	assert 'pvpKills24' in dashboard


def test_boot_watermark(fix):
	boot_a = rd.boot_id(os.path.join(fix, 'LivingPopulation-decisions.jsonl'))
	boot_b = rd.boot_id(os.path.join(fix, 'decisions_boot2.jsonl'))
	assert boot_a and boot_b and boot_a != boot_b


def test_decisions_tail_window(fix):
	path = os.path.join(fix, 'LivingPopulation-decisions.jsonl')
	rows = rd.tail_decisions(path, limit=400)
	assert 100 < len(rows) <= 200
	mid_t = rows[len(rows) // 2]['t']
	fresh = rd.tail_decisions(path, since_ms=mid_t, limit=400)
	assert fresh and all(r['t'] > mid_t for r in fresh)


def test_decisions_subject_filter(fix):
	"""Лента досье: subject фильтрует журнал по боту, не меняя окна по t."""
	path = os.path.join(fix, 'LivingPopulation-decisions.jsonl')
	rows = rd.tail_decisions(path, limit=400, subject=153)
	assert 0 < len(rows) <= 6
	assert all(r['id'] == 153 for r in rows)
	all_rows = rd.tail_decisions(path, limit=400)
	assert len(rows) < len(all_rows)


def test_deep_window_reaches_beyond_ticker_tail(tmp_path):
	"""Досье читает глубже тикера: строка бота за пределами 2 МБ хвоста видна.

	Темп живого журнала ~10 МБ/час: мелкое окно = ~13 минут, драма старше
	недостижима (килл Draomir 24-12). Глубокое окно с subject-префильтром
	по сырой строке («"id":7,») достаёт её без полного парса 16 МБ."""
	path = tmp_path / 'deep.jsonl'
	head = json.dumps({'t': 1, 'sim': 'x', 'id': 7, 'name': 'Deep', 'activity': 'hunting',
	                   'text': 'Was killed by Head (a bot) (1x): remembers it'})
	tail = json.dumps({'t': 3, 'sim': 'x', 'id': 7, 'name': 'Deep', 'activity': 'hunting',
	                   'text': 'Enchanted its Stick to +1'})
	with open(path, 'w', encoding='utf-8') as fh:
		fh.write(head + '\n')
		for i in range(24000):  # ~2.6 МБ рутины чужого бота — глубже тикер-хвоста
			fh.write(json.dumps({'t': 2, 'sim': 'x', 'id': 8, 'name': 'P', 'activity': 'hunting',
			                     'text': 'Keeps hunting no.%d' % i}) + '\n')
		fh.write(tail + '\n')
	deep = rd.tail_decisions(str(path), subject=7, deep=True)
	shallow = rd.tail_decisions(str(path), subject=7)
	assert [r['t'] for r in deep] == [1, 3]  # голова и хвост бота в глубоком окне
	assert [r['t'] for r in shallow] == [3]  # тикер головы не видит


def test_deep_subject_matches_shallow_on_corpus(fix):
	"""На малом корпусе глубокое окно = мелкому: префильтр не теряет строк."""
	path = os.path.join(fix, 'LivingPopulation-decisions.jsonl')
	deep = rd.tail_decisions(path, limit=400, subject=153, deep=True)
	shallow = rd.tail_decisions(path, limit=400, subject=153)
	assert deep == shallow


def test_stable_reader_tolerates_torn_write(fix, tmp_path, snapshot):
	"""Обрыв посреди записи не роняет ридер: прежние данные + возраст по mtime."""
	import shutil
	path = tmp_path / 'torn.json'
	shutil.copy(os.path.join(fix, 'LivingPopulation.json'), path)
	reader = StableJsonReader(str(path))
	data, age = reader.read()
	assert len(data['bots']) == 80 and age is not None
	with open(path, 'w', encoding='utf-8') as fh:
		fh.write('{"bots": [{"id": 1, "name": "tor')  # оборвали посреди записи
	data2, age2 = reader.read()
	assert data2 == data  # прежнее хорошее значение
	assert age2 is not None  # но возраст виден: mtime свежий


def test_stable_reader_recovers_after_torn(fix, tmp_path, snapshot):
	import shutil
	path = tmp_path / 'torn2.json'
	shutil.copy(os.path.join(fix, 'LivingPopulation.json'), path)
	reader = StableJsonReader(str(path))
	reader.read()
	with open(path, 'w', encoding='utf-8') as fh:
		fh.write('{"bots": [{"id": 9}]}')
	time.sleep(0.02)
	data, _ = reader.read()
	assert data['bots'][0]['id'] == 9  # валидная запись подхватилась сразу
