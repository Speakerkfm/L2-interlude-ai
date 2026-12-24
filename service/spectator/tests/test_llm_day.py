"""L4: T-18/T-19 — «День любимца»: кэш, бюджет, бэкофф, деградация.

Brain подменён: ни одного живого вызова. Проверяется дисциплина клиента,
не прозительность модели (это приёмка глазами на стенде, WBS T-20).
"""

import json

import pytest

fastapi = pytest.importorskip('fastapi')
from fastapi.testclient import TestClient

from service.spectator.arena import llm
from service.spectator.arena.api.app import create_app
from service.spectator.arena.store import Store


class StubState:
	class cfg:
		store_path = ''
		brain_url = 'http://brain-mock'
		llm_daily_budget = 2

	def snapshot(self):
		return {'bots': [{'id': 7, 'name': 'Hero', 'level': 55}]}, 0

	def dashboard(self):
		return {'botStatus': {'7': {'rank': 3, 'delta': 2, 'dream': 'own +4 gear'}}}, 0

	decisions_path = ''  # нет файла -> факты пусты, деградация честная


@pytest.fixture()
def client(tmp_path, monkeypatch):
	store = Store(str(tmp_path / 'arena.db'))
	calls = []

	def fake_brain(cfg, name, body, timeout=60):
		calls.append(body)
		return 'Жил-был бот на свете.\n\nИ продолжал жить.'

	monkeypatch.setattr(llm, '_call_brain', fake_brain)
	monkeypatch.setattr(llm, '_facts_for_bot', lambda state, bot_id: ('Header', ['[sim] act: did a thing']))
	client = TestClient(create_app(StubState(), store))
	client.post('/api/auth/register', json={'login': 'dayfan', 'password': 'pass'})
	client.post('/api/me/favorites', json={'botId': 7})
	client._calls = calls
	client._store = store
	return client


def test_day_first_call_then_cache(client):
	r1 = client.get('/api/me/favorites/day/7')
	assert r1.status_code == 200
	assert r1.json()['cached'] is False and 'Жил-был бот' in r1.json()['text']
	assert r1.json()['ts'] > 0 and r1.json()['next'] > r1.json()['ts'], 'метка выпуска обязательна'
	r2 = client.get('/api/me/favorites/day/7')
	assert r2.json()['cached'] is True
	assert r2.json()['ts'] == r1.json()['ts'], 'кэш-хит сохраняет время составления'
	assert len(client._calls) == 1, 'кэш-хит не должен тратить вызов'


def test_day_budget_exhausted_degrades(client):
	client._store.llm_record_call()
	client._store.llm_record_call()  # бюджет 2 исчерпан
	r = client.get('/api/me/favorites/day/7')
	assert r.json()['cached'] is False
	assert r.json()['text'].startswith('День по фактам'), 'исчерпанный бюджет = деградация'
	assert r.json()['llmToday'] == 2


def test_day_brain_down_degrades(client, monkeypatch):
	monkeypatch.setattr(llm, '_call_brain', lambda cfg, name, body, timeout=60: '')
	client._store.grant(client._store.verify('dayfan', 'pass'), 'noop', 0)  # не влияет
	day = llm.day_for_favorite(StubState(), client._store, StubState.cfg, 12345)
	assert day['text'].startswith('День по фактам')
	assert day['ts'] > 0 and day['next'] > day['ts']


def test_day_requires_favorite(client):
	r = client.get('/api/me/favorites/day/99')
	assert r.status_code == 404
