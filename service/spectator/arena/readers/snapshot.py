"""Стабильное чтение JSON-артефактов, которые движок перезаписывает на лету.

Движок пишет снапшот и dashboard непрерывно; чтение во время записи может
поймать оборванный JSON. Стратегия (docs/spectator-testing.md §2): один
ретрай, при повторном провале — последнее хорошее значение. Возраст всё
равно виден в health по mtime.
"""

import json
import os
import time


class StableJsonReader:
	"""Кэширующий ридер одного JSON-файла с допуском обрывов записи."""

	def __init__(self, path):
		self.path = path
		self._mtime = 0.0
		self._data = None

	def _load(self):
		with open(self.path, encoding='utf-8') as fh:
			return json.load(fh)

	def read(self):
		"""Возвращает (data, age_seconds); при обрыве — прежний data, возраст по mtime."""
		try:
			mtime = os.path.getmtime(self.path)
		except OSError:
			return self._data, None
		age = max(0.0, time.time() - mtime)
		if mtime != self._mtime or self._data is None:
			for attempt in (0, 1):
				try:
					self._data = self._load()
					self._mtime = mtime
					break
				except (json.JSONDecodeError, UnicodeDecodeError, OSError):
					if attempt == 0:
						time.sleep(0.15)
		return self._data, age


def read_snapshot(reader):
	"""Снапшот LivingPopulation.json: dict с bots/clans/byLevelBand/writtenAt."""
	data, age = reader.read()
	return data, age
