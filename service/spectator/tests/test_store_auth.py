"""L4: SP-1 T-15/T-16 — хранилище и аккаунты.

Миграции с нуля и повторно, ledger-баланс = сумма записей, лимит любимцев,
дубль логина, 401 на неверный пароль, истечение сессии, ratings-лимит логина.
"""

import os
import time

import pytest

fastapi = pytest.importorskip('fastapi')
from fastapi.testclient import TestClient

from service.spectator.arena.api.app import create_app
from service.spectator.arena.store import START_BALANCE, Store


class StubState:
	"""/api/world и прочее не нужны этому сюиту — только структура cfg."""
	class cfg:
		store_path = ''

	def snapshot(self):
		return {'bots': [{'id': 1, 'name': 'Bot1', 'level': 55}, {'id': 2, 'name': 'Bot2', 'level': 30}]}, 0

	def dashboard(self):
		return {'botStatus': {'1': {'rank': 5, 'delta': 2, 'score': 0.7, 'title': 'Veteran', 'dream': 'own +4 gear'}}}, 0


@pytest.fixture()
def client(tmp_path):
	store = Store(str(tmp_path / 'arena.db'))
	return TestClient(create_app(StubState(), store))


def test_migrations_idempotent(tmp_path):
	path = str(tmp_path / 'arena.db')
	Store(path)  # с нуля
	Store(path)  # повторно: schema_migrations не даёт повторного DDL
	from service.spectator.arena.store import _migrations
	with Store(path).db() as cur:
		assert cur.execute('SELECT COUNT(*) FROM schema_migrations').fetchone()[0] == len(_migrations())


def test_register_login_flow(client):
	r = client.post('/api/auth/register', json={'login': 'watcher', 'password': 'secret'})
	assert r.status_code == 200 and r.json()['balance'] == START_BALANCE
	assert 'arena_session' in r.cookies

	r2 = client.post('/api/auth/register', json={'login': 'watcher', 'password': 'other'})
	assert r2.status_code == 409  # дубль логина отклонён

	me = client.get('/api/me')
	assert me.status_code == 200 and me.json()['login'] == 'watcher'
	assert me.json()['balance'] == START_BALANCE


def test_login_wrong_password_401(client):
	client.post('/api/auth/register', json={'login': 'w22', 'password': 'right'})
	r = client.post('/api/auth/login', json={'login': 'w22', 'password': 'wrong'})
	assert r.status_code == 401
	r_ok = client.post('/api/auth/login', json={'login': 'w22', 'password': 'right'})
	assert r_ok.status_code == 200 and 'arena_session' in r_ok.cookies


def test_login_rate_limit(client):
	client.post('/api/auth/login', json={'login': 'x', 'password': 'y'})  # неудачная
	for _ in range(9):
		client.post('/api/auth/login', json={'login': 'x', 'password': 'y'})
	r = client.post('/api/auth/login', json={'login': 'x', 'password': 'y'})
	assert r.status_code == 429


def test_me_requires_session(client):
	assert client.get('/api/me').status_code == 401


def test_favorites_limit_and_flow(client):
	client.post('/api/auth/register', json={'login': 'fan', 'password': 'pass'})
	for bot_id in (1, 2):
		r = client.post('/api/me/favorites', json={'botId': bot_id})
		assert r.status_code == 200
	dup = client.post('/api/me/favorites', json={'botId': 1})
	assert dup.status_code == 200  # повтор — идемпотентен, не занимает слот
	missing = client.post('/api/me/favorites', json={'botId': 999})
	assert missing.status_code == 404
	bad = client.post('/api/me/favorites', json={'botId': 'one'})
	assert bad.status_code == 422
	assert client.get('/api/me/favorites/cards').json()['cards'][0]['name'] == 'Bot1'


def test_logout_kills_session(client):
	client.post('/api/auth/register', json={'login': 'out', 'password': 'pass'})
	assert client.get('/api/me').status_code == 200
	client.post('/api/auth/logout')
	assert client.get('/api/me').status_code == 401


def test_expired_session_cleaned(tmp_path):
	store = Store(str(tmp_path / 'arena.db'))
	uid = store.register('ttl', 'pass')
	token = store.create_session(uid, ttl_seconds=-1)  # уже истекла
	assert store.user_for_token(token) is None
	with store.db() as cur:
		assert cur.execute('SELECT COUNT(*) FROM sessions').fetchone()[0] == 0


def test_ledger_append_only_balance(tmp_path):
	store = Store(str(tmp_path / 'arena.db'))
	uid = store.register('led', 'pass')
	store.grant(uid, 'test-grant', 50, 'проверка')
	assert store.balance(uid) == START_BALANCE + 50
	with store.db() as cur:
		rows = cur.execute('SELECT kind, delta FROM ledger WHERE user_id=?', (uid,)).fetchall()
	assert len(rows) == 2  # signup + grant; никаких DELETE
