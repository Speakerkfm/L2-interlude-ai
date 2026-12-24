"""L4: API на TestClient поверх корпуса. Скипается чисто без fastapi
(паттерн «python brain tests (skipped)»), на стенде — полноценный прогон."""

import json
import os

import pytest

fastapi = pytest.importorskip('fastapi')
from fastapi.testclient import TestClient

from service.spectator.arena.api.app import create_app
from service.spectator.arena.state import AppState


class FixtureState(AppState):
	"""Состояние на корпусе: БД — golden-фейк из конftest-контракта."""

	def __init__(self, cfg, fake):
		super().__init__(cfg)
		self.fake = fake

	def db_ping(self):
		return 0.1

	def char(self, bot_id):
		from service.spectator.arena.readers import db as db_reader
		return db_reader.fetch_char(self.fake, bot_id)

	def items(self, char_id):
		from service.spectator.arena.readers import db as db_reader
		return db_reader.fetch_items(self.fake, char_id)


@pytest.fixture()
def client(fix, snapshot, golden, tmp_path):
	class Cfg:
		log_dir = fix
		build_id = 'test'
		store_path = str(tmp_path / 'arena.db')
		db_host = ''
		db_user = ''
		db_db_pass = ''
		db_name = ''

	class Conn:
		def cursor(self):
			class Cur:
				def __enter__(self):
					return self

				def __exit__(self, *e):
					return False

				def execute(self, sql, params=None):
					return None

				def fetchone(self):
					return None

			return Cur()

	from service.spectator.arena.store import Store
	state = FixtureState(Cfg(), _FakeGolden(golden))
	store = Store(str(tmp_path / 'arena.db'))
	return TestClient(create_app(state, store))


class _FakeGolden:
	def __init__(self, golden):
		self.golden = golden

	def cursor(self):
		from conftest import FakeCursor
		return FakeCursor(self.golden)


def test_world(client):
	r = client.get('/api/world')
	assert r.status_code == 200
	body = r.json()
	assert body['crowns'] and 'pvp24' in body


def test_ladder_grade_filter(client):
	r = client.get('/api/ladder', params={'grade': 'B'})
	assert r.status_code == 200
	body = r.json()
	assert body['n'] > 0 and all(x['grade'] == 'B' for x in body['rows'])
	assert body['rows'][0]['place'] == 1


def test_ladder_bad_sort_falls_back(client):
	body = client.get('/api/ladder', params={'sort': 'nonsense'}).json()
	assert body['sort'] == 'score'


def test_ladder_all_grade_is_world(client):
	"""/api/ladder?grade=all: вся лестница, места = позиции в мире, уникальны."""
	body = client.get('/api/ladder', params={'grade': 'all'}).json()
	assert body['n'] >= 50, 'общая лестница покрывает весь корпус'
	places = [x['place'] for x in body['rows']]
	assert places == list(range(1, body['n'] + 1))


def test_bot_dossier_404(client):
	assert client.get('/api/bots/99999').status_code == 404


def test_bot_dossier_with_golden_db(client, golden):
	bot_id = int(list(golden['chars'])[0])
	body = client.get('/api/bots/%d' % bot_id).json()
	assert body['name'] == golden['chars'][bot_id][1]
	assert body['gear']['paperdoll'] or body['inventory']


def test_bot_dossier_carries_own_events(client):
	"""Досье несёт события самого бота (сервер фильтрует журнал), не глобальный хвост."""
	body = client.get('/api/bots/24').json()
	assert 0 < len(body['events']) <= 12
	assert all(e['subject'] == 24 for e in body['events'])
	ts = [e['t'] for e in body['events']]
	assert ts == sorted(ts, reverse=True)  # новизна сверху


def test_clans(client):
	body = client.get('/api/clans').json()
	assert len(body['rows']) == 15
	assert all('treasury' in c for c in body['rows'])


def test_events_feed(client):
	body = client.get('/api/events', params={'limit': 50}).json()
	assert 0 < body['n'] <= 50
	assert all(e['v'] == 1 for e in body['events'])


def test_health_and_canary(client):
	body = client.get('/api/health').json()
	assert body['build'] == 'test'
	assert body['db']['ok'] is True
	assert body['canary']['ok'] is True
	assert body['canary']['snapshot'] == body['canary']['dashboard'] == 80
