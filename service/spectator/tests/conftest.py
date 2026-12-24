"""Общий контекст сьютов «Арены»: корпус фикстур + фейковая БД.

Фейк повторяет контракт readers.db (dict-курсор не нужен: ридер принимает
любой объект с .cursor()); golden-строки берём из замороженной выборки.
"""

import json
import os
import sys

import pytest

# Bootstrap: пакет service.spectator импортируем из корня репо при любом cwd
_REPO_ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
if _REPO_ROOT not in sys.path:
	sys.path.insert(0, _REPO_ROOT)

FIX = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'fixtures', 'spectator')


@pytest.fixture(scope='session')
def fix():
	return FIX


@pytest.fixture(scope='session')
def snapshot(fix):
	with open(os.path.join(fix, 'LivingPopulation.json'), encoding='utf-8') as fh:
		return json.load(fh)


@pytest.fixture(scope='session')
def dashboard(fix):
	with open(os.path.join(fix, 'BotAi-dashboard.json'), encoding='utf-8') as fh:
		return json.load(fh)


class FakeCursor:
	def __init__(self, golden):
		self.golden = golden
		self._rows = []

	def execute(self, sql, params=None):
		params = params or (None,)
		if 'characters c JOIN' in sql:
			bid = params[0]
			self._rows = [self.golden['chars'][bid]] if bid in self.golden['chars'] else []
		elif 'FROM items' in sql:
			self._rows = self.golden['items'].get(params[0], [])
		else:
			self._rows = []

	def fetchone(self):
		return self._rows[0] if self._rows else None

	def fetchall(self):
		return list(self._rows)

	def __enter__(self):
		return self

	def __exit__(self, *exc):
		return False


class FakeConn:
	"""Контракт readers.db: cursor() с контекст-менеджером, params в execute."""

	def __init__(self, golden):
		self.golden = golden

	def cursor(self):
		return FakeCursor(self.golden)


@pytest.fixture(scope='session')
def golden(fix):
	with open(os.path.join(fix, 'db_golden.json'), encoding='utf-8') as fh:
		raw = json.load(fh)
	# JSON-дамп превращает int-ключи в строки; нормализуем к живому контракту
	raw['chars'] = {int(k): v for k, v in raw.get('chars', {}).items()}
	raw['items'] = {int(k): v for k, v in raw.get('items', {}).items()}
	return raw


@pytest.fixture()
def fake_conn(golden):
	class Conn(FakeConn):
		pass
	return Conn(golden)
