"""SP-4 (T-34/T-36/T-37): Прожектор — покупка, кап, возврат, boot-гашение,
врайтер request-файла (атомарный merge под конкуренцией), тумблер лавки.

Движок подменён файлом-фактом: арена пишет «shout» в LivingPopulation-requests.json,
ack читает из decisions-журнала (строки LivingSpotlight). Никаких живых вызовов.
"""

import json
import os
import threading
import time

import pytest

fastapi = pytest.importorskip('fastapi')
from fastapi.testclient import TestClient

from service.spectator.arena import requests as requests_writer
from service.spectator.arena.api.app import create_app
from service.spectator.arena.store import SPOTLIGHT_PRICE, Store

BOOT_A = 'boot-a-123'
BOOT_B = 'boot-b-456'


class ShopState:
	"""Стаб с прямым управлением: бут, снимок, свежесть журнала."""

	class cfg:
		store_path = ''
		card_scale = 1.0
		card_window_min = 0
		shop_enabled = True
		spotlight_window_sec = 2 * 3600
		log_dir = ''  # назначается фикстурой: каталог request-файла

	def __init__(self, boot=BOOT_A, fresh=5.0):
		self._boot = boot
		self._fresh = fresh
		self.path = '/dev/null'

	def snapshot(self):
		return {'bots': [{'id': 7, 'name': 'Hero', 'level': 55},
		                  {'id': 9, 'name': 'Runner', 'level': 40}]}, 0

	def dashboard(self):
		return {'botStatus': {}, 'kills': []}, 0

	def boot_id(self):
		return self._boot

	def ages(self):
		return {'decisions': self._fresh}

	@property
	def decisions_path(self):
		return self.path


@pytest.fixture()
def shop(tmp_path):
	state = ShopState()
	state.cfg.log_dir = str(tmp_path)
	state.path = str(tmp_path / 'decisions.jsonl')
	store = Store(str(tmp_path / 'arena.db'))
	client = TestClient(create_app(state, store))
	client.post('/api/auth/register', json={'login': 'patron', 'password': '1234'})
	client.state = state
	client.store = store
	client.req_file = os.path.join(str(tmp_path), 'LivingPopulation-requests.json')
	return client


def _buy(client, bot_id=7, text='Watch me!'):
	return client.post('/api/shop/spotlight', json={'botId': bot_id, 'text': text})


def _journal_write(client, rows):
	with open(client.state.path, 'w', encoding='utf-8') as fh:
		for r in rows:
			fh.write(json.dumps(r) + '\n')


def test_spotlight_purchase_charges_and_queues(shop):
	r = _buy(shop)
	assert r.status_code == 200, r.text
	body = r.json()
	assert body['balance'] == 1000 - SPOTLIGHT_PRICE
	assert shop.store.user_gifts(1)[0]['status'] == 'queued'
	shouts = requests_writer.read_shouts(shop.req_file)
	assert shouts == [{'id': 7, 'name': 'Hero', 'text': 'Watch me!'}]


def test_no_money_rejected(shop):
	shop.store.grant(1, 'test_drain', -(1000 - (SPOTLIGHT_PRICE - 1)), 'тест: почти без денег')
	assert shop.store.balance(1) == SPOTLIGHT_PRICE - 1
	assert _buy(shop).status_code == 402


def test_cap_holds_per_bot(shop):
	assert _buy(shop).status_code == 200
	assert _buy(shop, text='Again!').status_code == 429, 'кап: один на бота за окно'
	assert _buy(shop, bot_id=9).status_code == 200, 'другой бот — можно'


def test_text_validation(shop):
	assert _buy(shop, text='   ').status_code == 422
	assert _buy(shop, text='x' * 81).status_code == 422
	assert _buy(shop, text='x' * 80).status_code == 200


def test_unknown_bot_rejected(shop):
	assert _buy(shop, bot_id=999).status_code == 404


def test_boot_annul_refunds_queue(shop):
	assert _buy(shop).status_code == 200
	shop.state._boot = BOOT_B  # мир перезапущен: очередь бута A мертва
	shop.get('/api/shop')
	gifts = shop.store.user_gifts(1)
	assert gifts[0]['status'] == 'expired'
	assert shop.store.balance(1) == 1000, 'монеты возвращены — входа не было'


def test_delivered_ack_resolves(shop):
	_buy(shop, text='Watch me!')
	_journal_write(shop, [{'t': 1, 'sim': '2026-12-24 21:00', 'id': 7, 'name': 'Hero',
	                       'activity': 'hunting', 'text': 'Spotlight delivered: Watch me!'}])
	shop.get('/api/shop')
	assert shop.store.user_gifts(1)[0]['status'] == 'delivered'
	assert shop.store.balance(1) == 1000 - SPOTLIGHT_PRICE, 'дар состоялся — монеты не возвращаются'


def test_expired_ack_refunds(shop):
	_buy(shop, text='Anyone home?')
	_journal_write(shop, [{'t': 1, 'sim': '2026-12-24 21:00', 'id': 7, 'name': 'Hero',
	                       'activity': 'hunting', 'text': 'Spotlight expired: the bot stayed out of the world'}])
	shop.get('/api/shop')
	assert shop.store.user_gifts(1)[0]['status'] == 'expired'
	assert shop.store.balance(1) == 1000


def test_shop_toggle_off(shop):
	shop.state.cfg.shop_enabled = False
	assert _buy(shop).status_code == 503
	assert shop.get('/api/shop').json()['enabled'] is False


def test_writer_merge_under_threads(shop):
	"""T-36: параллельные покупки — ни один запрос не потерян и не задвоен."""
	errors = []

	def buyer(i):
		try:
			requests_writer.add_shouts(shop.state.cfg, [{'id': 7, 'name': 'Hero', 'text': 'line %d' % i}])
		except Exception as e:  # noqa: BLE001 — тест фиксирует любую потерю
			errors.append(e)

	threads = [threading.Thread(target=buyer, args=(i,)) for i in range(20)]
	for t in threads:
		t.start()
	for t in threads:
		t.join()
	assert not errors
	shouts = requests_writer.read_shouts(shop.req_file)
	assert len(shouts) == 20, 'все двадцать на месте'
	assert len({s['text'] for s in shouts}) == 20, 'без задвоений'


def test_writer_preserves_other_requests(shop):
	"""merge не топит чужие ключи: give/remove живут в том же файле."""
	path = shop.req_file
	with open(path, 'w', encoding='utf-8') as fh:
		json.dump({'give': [{'id': 7, 'itemId': 57, 'count': 100}]}, fh)
	requests_writer.add_shouts(shop.state.cfg, [{'id': 9, 'name': 'Runner', 'text': 'hi'}])
	root = json.load(open(path, encoding='utf-8'))
	assert root['give'][0]['count'] == 100, 'чужой запрос не тронут'
	assert len(root['shout']) == 1


def test_price_constant_is_owners_decision():
	assert SPOTLIGHT_PRICE == 250
