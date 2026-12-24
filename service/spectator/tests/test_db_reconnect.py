"""L4: реконнект к БД — wait_timeout MySQL убивает idle, conn не кешируется навсегда.

Сценарий: conn тихо умер (open=False) -> fetch отдаёт None, state
переподнимает соединение и повторяет — без рестарта сервиса.
"""

from service.spectator.arena.state import AppState


class StubConn:
	def __init__(self, fail):
		self.open = not fail

	def cursor(self):
		raise RuntimeError('dead connection')


def test_retry_db_reconnects_after_idle_kill(tmp_path, monkeypatch):
	class Cfg:
		log_dir = str(tmp_path)
		build_id = 'test'
		db_host = ''
		db_user = ''
		db_pass = ''
		db_name = ''

	state = AppState(Cfg())
	state._conn = StubConn(fail=True)  # сервер убил за wait_timeout
	made = []

	def fake_connect(cfg):
		made.append(1)
		return StubConn(fail=False)

	from service.spectator.arena.readers import db as db_reader
	monkeypatch.setattr(db_reader, 'connect', fake_connect)

	def fetch(conn):
		return 'char' if conn.open else None

	assert state._retry_db(fetch) == 'char'
	assert len(made) == 1, 'переподъём ровно один'


def test_retry_db_no_reconnect_when_alive(tmp_path):
	class Cfg:
		log_dir = str(tmp_path)
		build_id = 'test'
		db_host = ''
		db_user = ''
		db_pass = ''
		db_name = ''

	state = AppState(Cfg())
	state._conn = StubConn(fail=False)  # живой conn

	def fetch(conn):
		return 'char'

	assert state._retry_db(fetch) == 'char'
	assert state._conn.open, 'живой conn не трогаем'
