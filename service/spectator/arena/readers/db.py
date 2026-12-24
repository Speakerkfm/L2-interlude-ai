"""Read-only БД-ридер: персонаж, предметы, пинг. Креды — arena_ro (SELECT only).

Запросы — простые SELECT по ключу; формат таблиц проверяется drift-пробой
(docs/spectator-testing.md §2), не юнит-тестом против живой MySQL.
"""

import sys
import time


def connect(cfg):
	"""Соединение или None (сервис деградирует: досье без БД-секций)."""
	try:
		import pymysql
		return pymysql.connect(host=cfg.db_host, user=cfg.db_user,
		                       password=cfg.db_pass, database=cfg.db_name,
		                       connect_timeout=3, read_timeout=5)
	except Exception:
		return None


def ping(conn):
	"""Латентность SELECT 1 в мс или None."""
	try:
		start = time.perf_counter()
		with conn.cursor() as cur:
			cur.execute('SELECT 1')
			cur.fetchone()
		return round((time.perf_counter() - start) * 1000, 1)
	except Exception:
		return None

def alive(conn):
	"""Соединение живо (без SELECT: свойство pymysql, без сетевой поездки)."""
	return bool(getattr(conn, 'open', False))


def fetch_char(conn, bot_id):
	"""Персонаж бота: джойн living_population_bots.id → char_id → characters."""
	try:
		with conn.cursor() as cur:
			cur.execute(
				'SELECT c.charId, c.char_name, c.level, c.pvpkills, c.pkkills, c.clanid, c.online '
				'FROM characters c JOIN living_population_bots l ON l.char_id = c.charId '
				'WHERE l.id=%s', (bot_id,))
			row = cur.fetchone()
	except Exception:
		import traceback
		print('fetch_char(%s) failed:' % bot_id, file=sys.stderr)
		traceback.print_exc()
		return None
	if not row:
		return None
	return {'charId': row[0], 'name': row[1], 'level': row[2], 'pvpKills': row[3],
	        'pkKills': row[4], 'clanId': row[5], 'online': bool(row[6])}


def fetch_items(conn, char_id):
	"""items: снаряжение (PAPERDOLL) и сумка (INVENTORY), enchant и loc_data."""
	try:
		with conn.cursor() as cur:
			cur.execute(
				'SELECT object_id, item_id, count, enchant_level, loc, loc_data '
				'FROM items WHERE owner_id=%s ORDER BY loc DESC, item_id', (char_id,))
			rows = cur.fetchall()
	except Exception:
		return None
	items = []
	for row in rows:
		items.append({'objectId': row[0], 'itemId': row[1], 'count': row[2],
		              'enchant': row[3], 'loc': row[4], 'slot': row[5]})
	return items
