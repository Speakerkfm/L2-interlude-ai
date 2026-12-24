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
