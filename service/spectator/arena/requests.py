"""Врайтер LivingPopulation-requests.json (SP-4/T-36).

Движок забирает файл целиком одним ATOMIC_MOVE на тике резолвера
(LivingPopulationStateFiles.readRequests — паттерн доказан l2admin месяцами),
поэтому гонка записи исключена паттерном: прочитать-слить-записать под lock,
tmp + rename. Один процесс арены — одного threading.Lock достаточно.
"""

import json
import os
import threading

_merge_lock = threading.Lock()


def request_file_path(cfg):
	"""Файл запросов живёт рядом со снимком (тот же каталог логов движка)."""
	return os.path.join(cfg.log_dir, 'LivingPopulation-requests.json')


def add_shouts(cfg, entries):
	"""Атомарно добавляет shout-запросы: {id, name, text} каждый.

	Читает существующий файл (или пустой), расширяет список «shout»,
	пишет через tmp+rename. Возвращает число записанных записей.
	"""
	with _merge_lock:
		path = request_file_path(cfg)
		root = {}
		if os.path.exists(path):
			try:
				with open(path, encoding='utf-8') as fh:
					root = json.load(fh)
			except (OSError, ValueError):
				root = {}  # битый файл движок бы тоже выбросил: начинаем заново
		shouts = root.get('shout')
		if not isinstance(shouts, list):
			shouts = []
		shouts = shouts + list(entries)
		root['shout'] = shouts
		tmp = path + '.tmp'
		with open(tmp, 'w', encoding='utf-8') as fh:
			json.dump(root, fh, ensure_ascii=False)
		os.replace(tmp, path)
		return len(entries)


def read_shouts(path):
	"""Текущий список shout-записей файла (для тестов и наблюдения)."""
	try:
		with open(path, encoding='utf-8') as fh:
			root = json.load(fh)
		shouts = root.get('shout')
		return shouts if isinstance(shouts, list) else []
	except (OSError, ValueError):
		return []
