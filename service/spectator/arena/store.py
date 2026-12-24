"""SQLite-хранилище «Арены» (SP-1 T-15): юзеры, сессии, любимцы, ledger, кэш LLM.

Правила:
- миграции версионируются (schema_migrations), применяются только вперёд;
- ledger append-only: баланс = сумма записей, сезонный сброс — компенсирующая
  запись, не DELETE (WBS T-15);
- WAL: LAN-стенд, единственный uvicorn-воркер — читатели не блокируют писателя.
"""

import os
import secrets
import sqlite3
import time
from contextlib import contextmanager

from argon2 import PasswordHasher

START_BALANCE = 1000  # стартовый капитал зрителя (константа владельца, челлендж-сессия)


def _migrations():
	"""Версия -> DDL. Порядок фиксирован, применение только вперёд."""
	return {
		1: [
			'''CREATE TABLE users (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				login TEXT NOT NULL UNIQUE,
				pw_hash TEXT NOT NULL,
				created_at INTEGER NOT NULL
			)''',
			'''CREATE TABLE sessions (
				token TEXT PRIMARY KEY,
				user_id INTEGER NOT NULL REFERENCES users(id),
				expires_at INTEGER NOT NULL
			)''',
			'''CREATE TABLE favorites (
				user_id INTEGER NOT NULL REFERENCES users(id),
				bot_id INTEGER NOT NULL,
				added_at INTEGER NOT NULL,
				PRIMARY KEY (user_id, bot_id)
			)''',
			'''CREATE TABLE ledger (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				user_id INTEGER NOT NULL REFERENCES users(id),
				kind TEXT NOT NULL,
				delta INTEGER NOT NULL,
				note TEXT NOT NULL DEFAULT '',
				ts INTEGER NOT NULL
			)''',
			'''CREATE TABLE llm_cache (
				cache_key TEXT PRIMARY KEY,
				text TEXT NOT NULL,
				created_at INTEGER NOT NULL
			)''',
		],
		2: [
			'''CREATE TABLE llm_calls (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				day TEXT NOT NULL,
				ts INTEGER NOT NULL
			)''',
		],
	}


class Store:
	"""Один файл, WAL; соединения короткоживущие и всегда закрываются."""

	def __init__(self, path):
		self._path = path
		self._hasher = PasswordHasher()
		if os.path.dirname(path):
			os.makedirs(os.path.dirname(path), exist_ok=True)
		with self.db() as cur:
			cur.execute('PRAGMA journal_mode=WAL')
			cur.execute('CREATE TABLE IF NOT EXISTS schema_migrations (version INTEGER PRIMARY KEY, at INTEGER NOT NULL)')
			applied = {r[0] for r in cur.execute('SELECT version FROM schema_migrations')}
			for version, statements in sorted(_migrations().items()):
				if version in applied:
					continue
				for stmt in statements:
					cur.execute(stmt)
				cur.execute('INSERT INTO schema_migrations (version, at) VALUES (?, ?)', (version, int(time.time())))

	@contextmanager
	def db(self):
		conn = sqlite3.connect(self._path, timeout=10)
		conn.execute('PRAGMA foreign_keys=ON')
		conn.isolation_level = None  # autocommit; транзакции — явно BEGIN
		try:
			yield conn
		finally:
			conn.close()

	# -- юзеры и сессии ------------------------------------------------------

	def register(self, login, password):
		"""Новый юзер + стартовый капитал. None если логин занят."""
		pw_hash = self._hasher.hash(password)
		now = int(time.time())
		with self.db() as cur:
			try:
				cur.execute('BEGIN IMMEDIATE')
				uid = cur.execute('INSERT INTO users (login, pw_hash, created_at) VALUES (?, ?, ?)',
				                 (login, pw_hash, now)).lastrowid
				cur.execute('INSERT INTO ledger (user_id, kind, delta, note, ts) VALUES (?, ?, ?, ?, ?)',
				           (uid, 'signup', START_BALANCE, 'стартовый капитал', now))
				cur.execute('COMMIT')
				return uid
			except sqlite3.IntegrityError:
				cur.execute('ROLLBACK')
				return None

	def verify(self, login, password):
		"""user_id или None: единая точка проверки пароля."""
		with self.db() as cur:
			row = cur.execute('SELECT id, pw_hash FROM users WHERE login=?', (login,)).fetchone()
		if not row:
			return None
		try:
			self._hasher.verify(row[1], password)
		except Exception:
			return None
		return row[0]

	def create_session(self, user_id, ttl_seconds=14 * 86400):
		token = secrets.token_urlsafe(32)
		with self.db() as cur:
			cur.execute('INSERT INTO sessions (token, user_id, expires_at) VALUES (?, ?, ?)',
			            (token, user_id, int(time.time()) + ttl_seconds))
		return token

	def user_for_token(self, token):
		"""user_id или None; истёкшая сессия подчищается на месте."""
		if not token:
			return None
		with self.db() as cur:
			row = cur.execute('SELECT user_id, expires_at FROM sessions WHERE token=?', (token,)).fetchone()
			if not row:
				return None
			if row[1] < time.time():
				cur.execute('DELETE FROM sessions WHERE token=?', (token,))
				return None
			return row[0]

	def drop_session(self, token):
		with self.db() as cur:
			cur.execute('DELETE FROM sessions WHERE token=?', (token,))

	# -- любимцы -------------------------------------------------------------

	MAX_FAVORITES = 3  # константа владельца: узко и глубоко (челлендж-сессия)

	def add_favorite(self, user_id, bot_id):
		"""(ok, reason). Лимит 3 — правило владельца, не настройка."""
		with self.db() as cur:
			exists = cur.execute('SELECT 1 FROM favorites WHERE user_id=? AND bot_id=?', (user_id, bot_id)).fetchone()
			if exists:
				return True, 'уже в стойле'
			n = cur.execute('SELECT COUNT(*) FROM favorites WHERE user_id=?', (user_id,)).fetchone()[0]
			if n >= self.MAX_FAVORITES:
				return False, 'стойло полно: максимум %d любимцев' % self.MAX_FAVORITES
			cur.execute('INSERT INTO favorites (user_id, bot_id, added_at) VALUES (?, ?, ?)',
			            (user_id, bot_id, int(time.time())))
		return True, 'ok'

	def remove_favorite(self, user_id, bot_id):
		with self.db() as cur:
			cur.execute('DELETE FROM favorites WHERE user_id=? AND bot_id=?', (user_id, bot_id))

	def favorites(self, user_id):
		with self.db() as cur:
			return [r[0] for r in cur.execute('SELECT bot_id FROM favorites WHERE user_id=? ORDER BY added_at', (user_id,))]

	# -- ledger --------------------------------------------------------------

	def balance(self, user_id):
		with self.db() as cur:
			return cur.execute('SELECT COALESCE(SUM(delta), 0) FROM ledger WHERE user_id=?', (user_id,)).fetchone()[0]

	def grant(self, user_id, kind, delta, note=''):
		"""Единственный способ менять баланс: запись в ledger (append-only)."""
		with self.db() as cur:
			cur.execute('INSERT INTO ledger (user_id, kind, delta, note, ts) VALUES (?, ?, ?, ?, ?)',
			            (user_id, kind, delta, note, int(time.time())))

	# -- кэш LLM -------------------------------------------------------------

	def llm_get(self, cache_key, max_age_seconds):
		with self.db() as cur:
			row = cur.execute('SELECT text, created_at FROM llm_cache WHERE cache_key=?', (cache_key,)).fetchone()
		if not row or row[1] < time.time() - max_age_seconds:
			return None
		return row[0]

	def llm_put(self, cache_key, text):
		with self.db() as cur:
			cur.execute('INSERT OR REPLACE INTO llm_cache (cache_key, text, created_at) VALUES (?, ?, ?)',
			            (cache_key, text, int(time.time())))

	# -- бюджет LLM (T-18): brain несёт нагрузку мира, счётчик хранит честность --

	def llm_count_today(self):
		import datetime
		day = datetime.date.today().isoformat()
		with self.db() as cur:
			return cur.execute('SELECT COUNT(*) FROM llm_calls WHERE day=?', (day,)).fetchone()[0]

	def llm_record_call(self):
		import datetime
		with self.db() as cur:
			cur.execute('INSERT INTO llm_calls (day, ts) VALUES (?, ?)',
			            (datetime.date.today().isoformat(), int(time.time())))
