"""SQLite-хранилище «Арены» (SP-1 T-15): юзеры, сессии, любимцы, ledger, кэш LLM.

Правила:
- миграции версионируются (schema_migrations), применяются только вперёд;
- ledger append-only: баланс = сумма записей, сезонный сброс — компенсирующая
  запись, не DELETE (WBS T-15);
- WAL: LAN-стенд, единственный uvicorn-воркер — читатели не блокируют писателя.
"""

import json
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
		3: [
			'''CREATE TABLE cards (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				user_id INTEGER NOT NULL REFERENCES users(id),
				cadence INTEGER NOT NULL,
				slot INTEGER NOT NULL,
				boot_id INTEGER NOT NULL,
				opens_at INTEGER NOT NULL,
				closes_at INTEGER NOT NULL,
				status TEXT NOT NULL DEFAULT 'open',
				submitted_at INTEGER,
				resolved_at INTEGER,
				payout INTEGER NOT NULL DEFAULT 0,
				UNIQUE (user_id, cadence, slot, boot_id)
			)''',
			'''CREATE TABLE card_questions (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				card_id INTEGER NOT NULL REFERENCES cards(id),
				template_id TEXT NOT NULL,
				subject INTEGER,
				text TEXT NOT NULL,
				options_json TEXT NOT NULL,
				odds REAL NOT NULL,
				evidence_kind TEXT NOT NULL,
				evidence_hint TEXT NOT NULL,
				chosen INTEGER,
				odds_at_answer REAL,
				correct INTEGER,
				payout INTEGER,
				evidence TEXT
			)''',
			'''CREATE TABLE gift_boosts (
				bot_id INTEGER PRIMARY KEY,
				force REAL NOT NULL,
				active INTEGER NOT NULL DEFAULT 1,
				created_at INTEGER NOT NULL
			)''',
			'''CREATE TABLE base_rates (
				template_id TEXT PRIMARY KEY,
				hits INTEGER NOT NULL,
				total INTEGER NOT NULL
			)''',
		],
		4: [
			# SP-4/T-34: «Прожектор» — строка зрителя, которую живой бот кричит миру.
			# queued → delivered | expired(+возврат монет); смена бута гасит очередь.
			'''CREATE TABLE gifts (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				user_id INTEGER NOT NULL,
				bot_id INTEGER NOT NULL,
				kind TEXT NOT NULL,
				text TEXT NOT NULL,
				boot_id TEXT NOT NULL,
				status TEXT NOT NULL,
				created_at INTEGER NOT NULL,
				updated_at INTEGER NOT NULL
			)''',
			'CREATE INDEX IF NOT EXISTS idx_gifts_bot ON gifts (bot_id, status)',
			'CREATE INDEX IF NOT EXISTS idx_gifts_user ON gifts (user_id, created_at)',
		],
		5: [
			# SP-5/T-25: сезоны — границы, снапшот лестницы на старте, резюме на закрытии.
			'''CREATE TABLE seasons (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				name TEXT NOT NULL,
				opened_at INTEGER NOT NULL,
				closed_at INTEGER,
				ladder_open TEXT NOT NULL,
				ladder_close TEXT,
				resume TEXT
			)''',
			'''CREATE TABLE season_cards (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				season_id INTEGER NOT NULL,
				user_id INTEGER NOT NULL,
				status TEXT NOT NULL,
				payout INTEGER NOT NULL DEFAULT 0,
				created_at INTEGER NOT NULL,
				UNIQUE (season_id, user_id)
			)''',
			'''CREATE TABLE season_questions (
				id INTEGER PRIMARY KEY AUTOINCREMENT,
				card_id INTEGER NOT NULL,
				template_id TEXT NOT NULL,
				subject INTEGER,
				text TEXT NOT NULL,
				options_json TEXT NOT NULL,
				odds REAL NOT NULL,
				chosen INTEGER,
				correct INTEGER,
				payout INTEGER,
				evidence TEXT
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

	# -- карты предсказаний (SP-2) --------------------------------------------

	def ensure_card(self, user_id, cadence, slot, boot_id, opens_at, closes_at):
		"""Идемпотентное открытие окна: дубль слота невозможен (UNIQUE).
		Возвращает (card_id, created)."""
		with self.db() as cur:
			try:
				cur.execute('BEGIN IMMEDIATE')
				row = cur.execute(
					'SELECT id FROM cards WHERE user_id=? AND cadence=? AND slot=? AND boot_id=?',
					(user_id, cadence, slot, boot_id)).fetchone()
				if row:
					cur.execute('COMMIT')
					return row[0], False
				card_id = cur.execute(
					'INSERT INTO cards (user_id, cadence, slot, boot_id, opens_at, closes_at) '
					'VALUES (?, ?, ?, ?, ?, ?)',
					(user_id, cadence, slot, boot_id, opens_at, closes_at)).lastrowid
				cur.execute('COMMIT')
				return card_id, True
			except sqlite3.IntegrityError:
				cur.execute('ROLLBACK')
				row = cur.execute(
					'SELECT id FROM cards WHERE user_id=? AND cadence=? AND slot=? AND boot_id=?',
					(user_id, cadence, slot, boot_id)).fetchone()
				return (row[0], False) if row else (None, False)

	def add_question(self, card_id, template_id, subject, text, options, odds, evidence_kind, evidence_hint):
		"""Вопрос карты: кэф впаян на момент генерации (решение №4)."""
		with self.db() as cur:
			return cur.execute(
				'INSERT INTO card_questions (card_id, template_id, subject, text, options_json, odds, '
				'evidence_kind, evidence_hint) VALUES (?, ?, ?, ?, ?, ?, ?, ?)',
				(card_id, template_id, subject, text, json.dumps(options, ensure_ascii=False),
				 odds, evidence_kind, evidence_hint)).lastrowid

	def card(self, card_id):
		with self.db() as cur:
			row = cur.execute('SELECT * FROM cards WHERE id=?', (card_id,)).fetchone()
		return _card_row(row) if row else None

	def card_by_slot(self, user_id, cadence, slot, boot_id):
		with self.db() as cur:
			row = cur.execute('SELECT * FROM cards WHERE user_id=? AND cadence=? AND slot=? AND boot_id=?',
			                  (user_id, cadence, slot, boot_id)).fetchone()
		return _card_row(row) if row else None

	def submit_answers(self, card_id, answers):
		"""Один заход (T-29): дубль-сабмит отклонён; кэф фиксируется на отправку.
		answers = {question_id: chosen}. Возвращает (ok, reason)."""
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			status = cur.execute('SELECT status FROM cards WHERE id=?', (card_id,)).fetchone()
			if not status:
				cur.execute('ROLLBACK')
				return False, 'карта не найдена'
			if status[0] != 'open':
				cur.execute('ROLLBACK')
				return False, 'ответы уже приняты'
			n = 0
			for qid, chosen in answers.items():
				row = cur.execute('SELECT odds FROM card_questions WHERE id=? AND card_id=?',
				                  (qid, card_id)).fetchone()
				if not row:
					cur.execute('ROLLBACK')
					return False, 'вопрос не из этой карты'
				cur.execute('UPDATE card_questions SET chosen=?, odds_at_answer=? WHERE id=?',
				            (int(chosen), row[0], qid))
				n += 1
			if not n:
				cur.execute('ROLLBACK')
				return False, 'пустая карта'
			cur.execute('UPDATE cards SET status=?, submitted_at=? WHERE id=?',
			            ('submitted', int(time.time() * 1000), card_id))
			cur.execute('COMMIT')
			return True, 'ok'

	def questions(self, card_id):
		with self.db() as cur:
			rows = cur.execute('SELECT * FROM card_questions WHERE card_id=? ORDER BY id', (card_id,)).fetchall()
		out = []
		for r in rows:
			q = _question_row(r)
			q['options'] = json.loads(q['options_json'])
			out.append(q)
		return out

	def user_cards(self, user_id, limit=12):
		"""Свежие карты юзера: сверху новые."""
		with self.db() as cur:
			rows = cur.execute(
				'SELECT * FROM cards WHERE user_id=? ORDER BY slot DESC, cadence DESC LIMIT ?',
				(user_id, limit)).fetchall()
		return [_card_row(r) for r in rows]

	def finish_card(self, card_id, status, payout, results, cap_cut=0):
		"""Резолв/аннуляция: статус, выплаты вопросов, ledger (append-only).
		results = [{question_id, correct, payout, evidence, template_id, hit}]"""
		now = int(time.time())
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			for r in results:
				cur.execute('UPDATE card_questions SET correct=?, payout=?, evidence=? WHERE id=?',
				            (r['correct'], r['payout'], r['evidence'], r['question_id']))
				cur.execute('INSERT INTO base_rates (template_id, hits, total) VALUES (?, ?, 1) '
				            'ON CONFLICT(template_id) DO UPDATE SET hits=hits+?, total=total+1',
				            (r['template_id'], int(r['hit']), int(r['hit'])))
			cur.execute('UPDATE cards SET status=?, resolved_at=?, payout=? WHERE id=?',
			            (status, now, payout, card_id))
			if payout > 0:
				user_id = cur.execute('SELECT user_id FROM cards WHERE id=?', (card_id,)).fetchone()[0]
				note = 'зачёт карты #%d%s' % (card_id, ', потолок обрезал %d' % cap_cut if cap_cut else '')
				cur.execute('INSERT INTO ledger (user_id, kind, delta, note, ts) VALUES (?, ?, ?, ?, ?)',
				            (user_id, 'card_payout', payout, note, now))
			cur.execute('COMMIT')

	def today_payouts(self, user_id):
		"""Сумма выплат за сегодня — для суточного потолка 800."""
		import datetime
		midnight = int(datetime.datetime.combine(
			datetime.date.today(), datetime.time.min).timestamp())
		with self.db() as cur:
			return cur.execute(
				'SELECT COALESCE(SUM(delta), 0) FROM ledger WHERE user_id=? AND kind=? AND ts>=?',
				(user_id, 'card_payout', midnight)).fetchone()[0]

	def base_rate(self, template_id):
		"""(hits, total) наблюдений шаблона — для честного кэфа."""
		with self.db() as cur:
			row = cur.execute('SELECT hits, total FROM base_rates WHERE template_id=?',
			                  (template_id,)).fetchone()
		return (row[0], row[1]) if row else (0, 0)

	# -- линия даров (T-32, v2-инактивна) --------------------------------------

	def mark_gift(self, bot_id, force):
		with self.db() as cur:
			cur.execute('INSERT OR REPLACE INTO gift_boosts (bot_id, force, active, created_at) '
			            'VALUES (?, ?, 1, ?)', (bot_id, float(force), int(time.time())))

	def gift_force(self, bot_id):
		with self.db() as cur:
			row = cur.execute('SELECT force FROM gift_boosts WHERE bot_id=? AND active=1', (bot_id,)).fetchone()
		return row[0] if row else 0.0

	# -- Прожектор (SP-4/T-34): покупка, кап, возврат --------------------------

	def spotlight_cap_ok(self, bot_id, window_seconds):
		"""Кап: один Прожектор на бота за окно (прод 2ч) — глобально: движок держит
		одну строку на бота, второй дар того же бота ждал бы вечно."""
		since = int(time.time()) - window_seconds
		with self.db() as cur:
			row = cur.execute(
				'SELECT COUNT(*) FROM gifts WHERE bot_id=? AND kind=? '
				'AND created_at>=? AND status IN ("queued","delivered")',
				(bot_id, 'spotlight', since)).fetchone()
		return row[0] == 0

	def add_gift(self, user_id, bot_id, kind, text, boot_id):
		"""Покупка: строка в очереди, монеты списаны через grant (append-only)."""
		now = int(time.time())
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			cur.execute('INSERT INTO gifts (user_id, bot_id, kind, text, boot_id, status, created_at, updated_at) '
			            'VALUES (?, ?, ?, ?, ?, "queued", ?, ?)',
			            (user_id, bot_id, kind, text, boot_id, now, now))
			gift_id = cur.execute('SELECT MAX(id) FROM gifts').fetchone()[0]
			cur.execute('INSERT INTO ledger (user_id, kind, delta, note, ts) VALUES (?, ?, ?, ?, ?)',
			            (user_id, 'gift_' + kind, -SPOTLIGHT_PRICE, 'прожектор боту #%d' % bot_id, now))
			cur.execute('COMMIT')
		return gift_id

	def user_gifts(self, user_id, limit=10):
		with self.db() as cur:
			rows = cur.execute(
				'SELECT id, bot_id, kind, text, status, created_at FROM gifts '
				'WHERE user_id=? ORDER BY id DESC LIMIT ?', (user_id, limit)).fetchall()
		return [{'id': r[0], 'bot_id': r[1], 'kind': r[2], 'text': r[3],
		         'status': r[4], 'created_at': r[5]} for r in rows]

	def gift_status_set(self, gift_id, status, refund=False):
		"""Финализация: delivered/expired; expired возвращает монеты (дар не состоялся)."""
		now = int(time.time())
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			row = cur.execute('SELECT user_id, status FROM gifts WHERE id=?', (gift_id,)).fetchone()
			if not row or row[1] != 'queued':
				cur.execute('COMMIT')
				return False
			cur.execute('UPDATE gifts SET status=?, updated_at=? WHERE id=?', (status, now, gift_id))
			if refund:
				cur.execute('INSERT INTO ledger (user_id, kind, delta, note, ts) VALUES (?, ?, ?, ?, ?)',
				            (row[0], 'gift_refund', SPOTLIGHT_PRICE,
				             'возврат: прожектор #%d не состоялся' % gift_id, now))
			cur.execute('COMMIT')
		return True

	def queued_gifts(self, boot_id):
		"""Очередь Прожектора текущего бута: id, bot_id, text."""
		with self.db() as cur:
			rows = cur.execute(
				'SELECT id, bot_id, text FROM gifts WHERE kind=? AND status="queued" AND boot_id=? '
				'ORDER BY id', ('spotlight', boot_id)).fetchall()
		return [{'id': r[0], 'bot_id': r[1], 'text': r[2]} for r in rows]

	def stale_queued_gifts(self, boot_id):
		"""Куплено при другом буте: мир умер вместе с очередью (T-34: рестарт гасит её)."""
		with self.db() as cur:
			rows = cur.execute(
				'SELECT id FROM gifts WHERE kind=? AND status="queued" AND boot_id<>?',
				('spotlight', boot_id)).fetchall()
		return [r[0] for r in rows]

	# -- сезоны (SP-5/T-25..T-40) ----------------------------------------------

	def open_season(self, name, ladder_open_json):
		"""Открыть сезон: один живой одновременно; снапшот лестницы на старте."""
		now = int(time.time())
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			row = cur.execute('SELECT id FROM seasons WHERE closed_at IS NULL').fetchone()
			if row:
				cur.execute('COMMIT')
				return None, 'сезон #%d ещё открыт' % row[0]
			cur.execute('INSERT INTO seasons (name, opened_at, ladder_open) VALUES (?, ?, ?)',
			            (name, now, ladder_open_json))
			season_id = cur.execute('SELECT MAX(id) FROM seasons').fetchone()[0]
			cur.execute('COMMIT')
		return season_id, None

	def close_season(self, season_id, ladder_close_json, resume):
		"""Закрыть сезон: финальный снапшот + резюме. False — сезон не открыт."""
		now = int(time.time())
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			row = cur.execute('SELECT closed_at FROM seasons WHERE id=?', (season_id,)).fetchone()
			if not row or row[0] is not None:
				cur.execute('COMMIT')
				return False
			cur.execute('UPDATE seasons SET closed_at=?, ladder_close=?, resume=? WHERE id=?',
			            (now, ladder_close_json, resume, season_id))
			cur.execute('COMMIT')
		return True

	def current_season(self):
		"""Открытый сезон или None: {id, name, opened_at}."""
		with self.db() as cur:
			row = cur.execute(
				'SELECT id, name, opened_at FROM seasons WHERE closed_at IS NULL ORDER BY id DESC').fetchone()
		return {'id': row[0], 'name': row[1], 'opened_at': row[2]} if row else None

	def season(self, season_id):
		"""Сезон целиком (для CLI и зачёта): все поля."""
		with self.db() as cur:
			row = cur.execute(
				'SELECT id, name, opened_at, closed_at, ladder_open, ladder_close, resume '
				'FROM seasons WHERE id=?', (season_id,)).fetchone()
		if not row:
			return None
		return {'id': row[0], 'name': row[1], 'opened_at': row[2], 'closed_at': row[3],
		        'ladder_open': row[4], 'ladder_close': row[5], 'resume': row[6]}

	def season_card_for(self, season_id, user_id, create=True):
		"""Карта сезона юзера: одна на сезон (UNIQUE); None, если не создаём и нет."""
		now = int(time.time())
		with self.db() as cur:
			row = cur.execute('SELECT id, status, payout FROM season_cards WHERE season_id=? AND user_id=?',
			                  (season_id, user_id)).fetchone()
			if row or not create:
				return {'id': row[0], 'status': row[1], 'payout': row[2]} if row else None
			cur.execute('INSERT INTO season_cards (season_id, user_id, status, created_at) '
			            'VALUES (?, ?, "open", ?)', (season_id, user_id, now))
			card_id = cur.execute('SELECT MAX(id) FROM season_cards').fetchone()[0]
		return {'id': card_id, 'status': 'open', 'payout': 0}

	def season_questions(self, card_id):
		with self.db() as cur:
			rows = cur.execute(
				'SELECT id, template_id, subject, text, options_json, odds, chosen, correct, payout, evidence '
				'FROM season_questions WHERE card_id=? ORDER BY id', (card_id,)).fetchall()
		out = []
		for r in rows:
			q = {'id': r[0], 'template_id': r[1], 'subject': r[2], 'text': r[3],
			     'odds': r[5], 'chosen': r[6], 'correct': r[7], 'payout': r[8], 'evidence': r[9]}
			try:
				q['options'] = json.loads(r[4])
			except (TypeError, ValueError):
				q['options'] = []
			out.append(q)
		return out

	def add_season_question(self, card_id, template_id, subject, text, options, odds):
		with self.db() as cur:
			return cur.execute(
				'INSERT INTO season_questions (card_id, template_id, subject, text, options_json, odds) '
				'VALUES (?, ?, ?, ?, ?, ?)',
				(card_id, template_id, subject, text, json.dumps(options, ensure_ascii=False), odds)).lastrowid

	def submit_season_answers(self, card_id, answers):
		"""Один заход на сезон: chosen впаян, статус submitted."""
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			row = cur.execute('SELECT status FROM season_cards WHERE id=?', (card_id,)).fetchone()
			if not row:
				cur.execute('COMMIT')
				return False, 'карта не найдена'
			if row[0] != 'open':
				cur.execute('COMMIT')
				return False, 'ответы уже приняты'
			for qid, choice in answers.items():
				cur.execute('UPDATE season_questions SET chosen=? WHERE id=? AND card_id=?',
				            (int(choice), int(qid), card_id))
			cur.execute('UPDATE season_cards SET status="submitted" WHERE id=?', (card_id,))
			cur.execute('COMMIT')
		return True, None

	def finish_season_card(self, card_id, payout, results):
		"""Зачёт сезона: correct/payout/evidence на вопросы, выплата в ledger."""
		now = int(time.time())
		with self.db() as cur:
			cur.execute('BEGIN IMMEDIATE')
			row = cur.execute('SELECT user_id, status, payout FROM season_cards WHERE id=?', (card_id,)).fetchone()
			if not row or row[1] != 'submitted':
				cur.execute('COMMIT')
				return False
			for res in results:
				cur.execute('UPDATE season_questions SET correct=?, payout=?, evidence=? WHERE id=?',
				            (res['correct'], res['payout'], res['evidence'], res['question_id']))
			cur.execute('UPDATE season_cards SET status="resolved", payout=? WHERE id=?', (payout, card_id))
			if payout > 0:
				cur.execute('INSERT INTO ledger (user_id, kind, delta, note, ts) VALUES (?, ?, ?, ?, ?)',
				            (row[0], 'season_payout', payout, 'зачёт карты сезона #%d' % card_id, now))
			cur.execute('COMMIT')
		return True

	def open_season_cards(self, season_id):
		"""Все карты сезона со статусом submitted: для зачёта при закрытии."""
		with self.db() as cur:
			rows = cur.execute('SELECT id, user_id FROM season_cards WHERE season_id=? AND status="submitted"',
			                  (season_id,)).fetchall()
		return [{'id': r[0], 'user_id': r[1]} for r in rows]

	def season_leaderboard(self, limit=10):
		"""Знатоки сезона: сумма season_payout по ledger (после закрытия)."""
		with self.db() as cur:
			rows = cur.execute(
				'SELECT l.user_id, u.login, SUM(l.delta) AS total FROM ledger l '
				'JOIN users u ON u.id = l.user_id WHERE l.kind="season_payout" '
				'GROUP BY l.user_id ORDER BY total DESC LIMIT ?', (limit,)).fetchall()
		return [{'user_id': r[0], 'login': r[1], 'total': r[2]} for r in rows]

	# -- кэш LLM -------------------------------------------------------------

	def llm_get(self, cache_key, max_age_seconds):
		"""Возвращает (текст, unix-время записи) либо None, если кэш протух."""
		with self.db() as cur:
			row = cur.execute('SELECT text, created_at FROM llm_cache WHERE cache_key=?', (cache_key,)).fetchone()
		if not row or row[1] < time.time() - max_age_seconds:
			return None
		return row[0], row[1]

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


_CARD_COLS = ('id', 'user_id', 'cadence', 'slot', 'boot_id', 'opens_at', 'closes_at',
              'status', 'submitted_at', 'resolved_at', 'payout')

# Прожектор (SP-4): цена из решения владельца, 250 монет.
SPOTLIGHT_PRICE = 250
_QUESTION_COLS = ('id', 'card_id', 'template_id', 'subject', 'text', 'options_json',
                  'odds', 'evidence_kind', 'evidence_hint', 'chosen', 'odds_at_answer',
                  'correct', 'payout', 'evidence')


def _card_row(row):
	"""sqlite-row → dict с именованными ключами."""
	return dict(zip(_CARD_COLS, row))


def _question_row(row):
	return dict(zip(_QUESTION_COLS, row))
