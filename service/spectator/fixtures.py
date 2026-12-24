"""Freeze/probe CLI для корпуса фикстур (docs/spectator-testing.md §2).

    python -m service.spectator.fixtures freeze [--live DIR] [--db]
    python -m service.spectator.fixtures probe   # сверка читателей с живым стендом

Freeze срезает живые артефакты в tests/fixtures/spectator/: 80 ботов
(стратифицированно по полосам уровней), все кланы, хвост decisions,
обрезанный dashboard, golden-выборку БД. Имена реальные — мир подлинный,
секретов в артефактах нет (БД-выборка — только SELECT-результаты).
"""

import json
import os
import sys

FIXTURES = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'tests', 'fixtures', 'spectator')
BOTS_IN_CORPUS = 80
STRATA = (  # (полоса, сколько взять) — по уровню, чтобы каждый грейд был живой
	(20, 39, 8), (40, 51, 28), (52, 60, 16), (61, 75, 8),
)


def _stratified_bots(bots):
	picked = []
	for low, high, take in STRATA:
		band = [b for b in bots if low <= b.get('level', 0) <= high]
		picked.extend(band[:take])
	if len(picked) < BOTS_IN_CORPUS:
		rest = [b for b in bots if b not in picked]
		picked.extend(rest[:BOTS_IN_CORPUS - len(picked)])
	return picked[:BOTS_IN_CORPUS]


def freeze(live_dir, with_db=False):
	os.makedirs(FIXTURES, exist_ok=True)
	snap = json.load(open(os.path.join(live_dir, 'LivingPopulation.json'), encoding='utf-8'))
	bots = _stratified_bots(snap['bots'])
	ids = {b['id'] for b in bots}
	bands = {}
	for b in bots:
		key = '%02d-%02d' % (b['level'] // 10 * 10, b['level'] // 10 * 10 + 9)
		bands[key] = bands.get(key, 0) + 1
	snap['bots'] = bots
	snap['total'] = len(bots)
	snap['byLevelBand'] = bands
	json.dump(snap, open(os.path.join(FIXTURES, 'LivingPopulation.json'), 'w', encoding='utf-8'), ensure_ascii=False)

	dash = json.load(open(os.path.join(live_dir, 'BotAi-dashboard.json'), encoding='utf-8'))
	dash['botStatus'] = {k: v for k, v in dash.get('botStatus', {}).items() if int(k) in ids}
	if dash.get('statusRace'):
		dash['statusRace']['n'] = len(dash['botStatus'])
	dash['events'] = dash.get('events', [])[:10]
	dash['kills'] = dash.get('kills', [])[:10]
	json.dump(dash, open(os.path.join(FIXTURES, 'BotAi-dashboard.json'), 'w', encoding='utf-8'), ensure_ascii=False)

	lines = open(os.path.join(live_dir, 'LivingPopulation-decisions.jsonl'), encoding='utf-8', errors='ignore').readlines()
	with open(os.path.join(FIXTURES, 'LivingPopulation-decisions.jsonl'), 'w', encoding='utf-8') as fh:
		fh.writelines(lines[-200:])
	rows = [json.loads(l) for l in lines[-4:]]
	for r in rows:
		r['t'] += 86400000
		r['sim'] = '2026-12-25 00:00'
		r['text'] = 'Second boot line'
	with open(os.path.join(FIXTURES, 'decisions_boot2.jsonl'), 'w', encoding='utf-8') as fh:
		for r in rows:
			fh.write(json.dumps(r, ensure_ascii=False) + '\n')

	if with_db:
		_freeze_db(bots[:3], dash)
	print('frozen: %d bots, %d clans, %d decision lines' % (len(bots), len(snap['clans']), min(200, len(lines))))


def _freeze_db(sample_bots, dash):
	import pymysql
	conn = pymysql.connect(host='localhost', user='root', database='l2jmobiusinterlude_dev')
	golden = {'chars': {}, 'items': {}}
	with conn.cursor() as cur:
		for bot in sample_bots:
			cur.execute('SELECT c.charId, c.char_name, c.level, c.pvpkills, c.pkkills, c.clanid, c.online '
			            'FROM characters c JOIN living_population_bots l ON l.char_id = c.charId '
			            'WHERE l.id=%s', (bot['id'],))
			row = cur.fetchone()
			if not row or row[1] != bot['name']:
				continue
			golden['chars'][bot['id']] = list(row)
			cur.execute('SELECT object_id, item_id, count, enchant_level, loc, loc_data '
			            'FROM items WHERE owner_id=%s ORDER BY loc DESC, item_id', (row[0],))
			golden['items'][row[0]] = [list(r) for r in cur.fetchall()]
	conn.close()
	json.dump(golden, open(os.path.join(FIXTURES, 'db_golden.json'), 'w', encoding='utf-8'))
	print('db golden: %d chars, %d item sets' % (len(golden['chars']), len(golden['items'])))


def probe():
	"""Drift-проба: читатели по живым файлам против golden-инвариантов."""
	from service.spectator.arena.readers import decisions as rd
	from service.spectator.arena.readers.snapshot import StableJsonReader
	from service.spectator.arena.domain.ladder import build_ladder
	root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
	live = os.path.join(root, 'L2J_Mobius_CT_0_Interlude github', 'dist', 'game', 'log')
	snap, _ = StableJsonReader(os.path.join(live, 'LivingPopulation.json')).read()
	dash, _ = StableJsonReader(os.path.join(live, 'BotAi-dashboard.json')).read()
	assert snap and dash, 'live sources blind'
	ladder = build_ladder(snap['bots'], dash['botStatus'])
	status_map = dash.get('botStatus', {})
	crossed = sum(1 for b in snap['bots'] if str(b['id']) in status_map)
	print('probe: bots=%d statusCrossed=%d ladderRows=%d boot=%s' % (
		len(snap['bots']), crossed, ladder['n'], rd.boot_id(os.path.join(live, 'LivingPopulation-decisions.jsonl'))))
	assert crossed == len(snap['bots']), 'status cross-check failed'
	print('probe OK')


if __name__ == '__main__':
	cmd = sys.argv[1] if len(sys.argv) > 1 else 'freeze'
	if cmd == 'freeze':
		root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
		live = os.environ.get('ARENA_SNAPSHOT_DIR') or os.path.join(
			root, 'L2J_Mobius_CT_0_Interlude github', 'dist', 'game', 'log')
		freeze(live, with_db='--db' in sys.argv)
	elif cmd == 'probe':
		probe()
