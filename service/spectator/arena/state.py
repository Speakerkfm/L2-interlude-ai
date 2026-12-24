"""Состояние «Арены»: кэши читателей, boot_id, возрасты, канарейки.

Эпизоды-не-тики: rejects контракта и смены boot_id копятся счётчиком окна,
а не логируются на каждый тик (docs/spectator-testing.md §0).
"""

import time

from .readers import decisions as decisions_reader
from .readers.snapshot import StableJsonReader


class AppState:
	"""Один на процесс. Пути — из конфига; кэши — mtime-инвалидация."""

	def __init__(self, cfg):
		self.cfg = cfg
		self._snapshot = StableJsonReader(_join(cfg.log_dir, 'LivingPopulation.json'))
		self._dashboard = StableJsonReader(_join(cfg.log_dir, 'BotAi-dashboard.json'))
		self.decisions_path = _join(cfg.log_dir, 'LivingPopulation-decisions.jsonl')
		self.stdout_path = _join(cfg.log_dir, 'stdout.log')
		self._conn = None
		self._rejects_window = 0

	def _db(self):
		"""Живое соединение: MySQL убивает idle-коннекты (wait_timeout),
		pymysql без autoreconnect — проверяем и переподнимаем."""
		from .readers import db as db_reader
		if self._conn is None or not db_reader.alive(self._conn):
			self._conn = db_reader.connect(self.cfg)
		return self._conn

	def snapshot(self):
		return self._snapshot.read()

	def dashboard(self):
		return self._dashboard.read()

	def boot_id(self):
		"""Маркер бута мира: stdout.log пересоздаётся при каждом старте сервера."""
		marker = decisions_reader.stdout_boot_id(self.stdout_path)
		return marker if marker else decisions_reader.boot_id(self.decisions_path)

	def ages(self):
		"""Возрасты источников для health: секунды или None (источник слеп)."""
		snap, age_snap = self.snapshot()
		dash, age_dash = self.dashboard()
		return {
			'snapshot': age_snap if snap else None,
			'dashboard': age_dash if dash else None,
			'decisions': decisions_reader.file_age(self.decisions_path),
		}

	def db_ping(self):
		from .readers import db as db_reader
		lat = db_reader.ping(self._db())
		if lat is None and not db_reader.alive(self._conn):
			self._conn = None
			lat = db_reader.ping(self._db())
		return lat

	def _retry_db(self, fn):
		"""Одна попытка + переподъём мёртвого коннекта + повтор.

		None легитимен и как «мёртвый conn», и как «не найдено» —
		лишний повтор безвреден (двойной None = тот же ответ).
		"""
		from .readers import db as db_reader
		result = fn(self._db())
		if result is None and self._conn is not None and not db_reader.alive(self._conn):
			self._conn = None
			result = fn(self._db())
		return result

	def char(self, bot_id):
		from .readers import db as db_reader
		return self._retry_db(lambda conn: db_reader.fetch_char(conn, bot_id))

	def items(self, char_id):
		from .readers import db as db_reader
		return self._retry_db(lambda conn: db_reader.fetch_items(conn, char_id))


	# -- окна карт (SP-2): срезы журнала и ленты смертей по времени ----------

	def tail_window(self, opens_at, closes_at):
		"""Строки журнала решений в [opens_at, closes_at] — правда окна."""
		rows = decisions_reader.tail_decisions(self.decisions_path, since_ms=opens_at, limit=4000, deep=True)
		return [r for r in rows if r.get('t', 0) <= closes_at]

	def kills_window(self, opens_at, closes_at):
		"""Киллы из dashboard в границах окна (ts — epoch ms)."""
		dash, _ = self.dashboard()
		kills = (dash or {}).get('kills', []) or []
		return [k for k in kills if opens_at <= (k.get('ts') or 0) <= closes_at]

	def note_rejects(self, count):
		self._rejects_window = count

	def canaries(self):
		"""Второй наблюдатель: независимые писатели должны сойтись."""
		snap, _ = self.snapshot()
		dash, _ = self.dashboard()
		if not snap or not dash:
			return {'ok': False, 'reason': 'sources-blind'}
		snap_n = len(snap.get('bots', []))
		dash_n = len(dash.get('botStatus', {}))
		return {'ok': snap_n == dash_n, 'snapshot': snap_n, 'dashboard': dash_n}

	def health(self):
		"""/api/health: различает «мир умер» и «Арена умерла»."""
		from .readers import db as db_reader
		conn_ok = self.db_ping()
		ages = self.ages()
		return {
			'build': self.cfg.build_id,
			'boot': self.boot_id(),
			'age': ages,
			'db': {'ok': conn_ok is not None, 'p95': conn_ok},
			'canary': self.canaries(),
			'contract_rejects': self._rejects_window,
			'generatedAt': int(time.time() * 1000),
		}


def _join(base, name):
	import os
	return os.path.join(base, name) if base else name
