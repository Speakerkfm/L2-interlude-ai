"""Чтение журнала решений движка: хвост окна по времени.

LivingPopulation-decisions.jsonl — append-only БЕЗ ротации при буте
(живой дрилл T-31 от 24-12: первая строка не маркер бута; бут-маркер —
stdout_boot_id). Каждая строка:
{"t": <epoch_ms>, "sim": "...", "id": <botId>, "name": "...",
 "activity": "...", "zone": "...", "text": "..."}
"""

import json
import os

TAIL_BYTES = 2 * 1024 * 1024  # ~5-6 тыс. строк — окно эфира с запасом


def boot_id(path):
	"""Boot_id = t (epoch ms) первой строки текущего журнала. None — если файла нет/пуст."""
	try:
		with open(path, encoding='utf-8') as fh:
			first = fh.readline()
		if not first.strip():
			return None
		return int(json.loads(first)['t'])
	except (OSError, ValueError, KeyError, TypeError, json.JSONDecodeError):
		return None


def boot_id(path):
	"""Boot_id = t (epoch ms) первой строки текущего журнала. None — если файла нет/пуст."""
	try:
		with open(path, encoding='utf-8') as fh:
			first = fh.readline()
		if not first.strip():
			return None
		return int(json.loads(first)['t'])
	except (OSError, ValueError, KeyError, TypeError, json.JSONDecodeError):
		return None


def stdout_boot_id(path):
	"""Boot-маркер мира: stdout.log пересоздаётся при каждом старте сервера
	(GameServerTask ротирует старый, java редиректит в новый). Идентичность
	файла = инод: сменился — мир перезапущен. Журнал решений append-only
	и НЕ ротируется при буте — первая строка не маркер (урок живого дрилла
	T-31 от 24-12)."""
	try:
		st = os.stat(path)
		return '%d-%d' % (st.st_ino, int(st.st_mtime))
	except OSError:
		return None
def file_age(path):
	try:
		return max(0.0, __import__('time').time() - os.path.getmtime(path))
	except OSError:
		return None


def tail_decisions(path, since_ms=None, limit=400, subject=None):
	"""Хвост журнала: события с t > since_ms, свежие в конце; subject —
	только строки этого бота (лента досье). Обрыв последней строки
	(движок пишет прямо сейчас) молча пропускается."""
	try:
		with open(path, 'rb') as fh:
			fh.seek(0, os.SEEK_END)
			size = fh.tell()
			fh.seek(max(0, size - TAIL_BYTES))
			chunk = fh.read().decode('utf-8', errors='ignore')
	except OSError:
		return []
	lines = chunk.split('\n')
	if size > TAIL_BYTES and lines:
		lines = lines[1:]  # первая — обрыванный хвост предыдущего куска
	events = []
	for line in lines:
		line = line.strip()
		if not line:
			continue
		try:
			row = json.loads(line)
			t = int(row['t'])
		except (ValueError, KeyError, TypeError, json.JSONDecodeError):
			continue
		if since_ms is not None and t <= since_ms:
			continue
		if subject is not None and row.get('id') != subject:
			continue
		events.append(row)
		if len(events) > limit * 2:
			events = events[-limit * 2:]
	return events[-limit:] if len(events) > limit else events
