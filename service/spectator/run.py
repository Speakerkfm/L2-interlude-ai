"""Вход «Арены»: конфиг из .env.local/окружения, uvicorn на 0.0.0.0 (LAN).

Запуск под omp-супервизией как `arena` (паттерн brain_service):
    python -m service.spectator.run
"""

import os
import sys

sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))

from service.spectator.arena.api.app import create_app
from service.spectator.arena.config import load_config
from service.spectator.arena.state import AppState
from service.spectator.arena.store import Store


def main():
	cfg = load_config()
	if not cfg.log_dir:
		raise SystemExit('ARENA_SNAPSHOT_DIR is not set (.env.local)')
	state = AppState(cfg)
	store = Store(cfg.store_path)
	app = create_app(state, store)
	import uvicorn
	uvicorn.run(app, host='0.0.0.0', port=cfg.port, log_level='warning')


if __name__ == '__main__':
	main()
