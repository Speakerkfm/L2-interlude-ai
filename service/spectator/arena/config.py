"""Конфиг «Арены»: всё из переменных окружения, секреты — в .env.local (gitignored)."""

import os
from dataclasses import dataclass


@dataclass
class ArenaConfig:
	port: int
	log_dir: str
	db_host: str
	db_user: str
	db_pass: str
	db_name: str
	build_id: str
	store_path: str
	brain_url: str
	llm_daily_budget: int
	card_scale: float
	card_window_min: int
	shop_enabled: bool
	spotlight_window_sec: int


def _parse_env_file(path):
	"""Минималистичный KEY=VALUE парсер: без зависимостей, кавычки срезаем."""
	values = {}
	try:
		with open(path, encoding='utf-8') as fh:
			for line in fh:
				line = line.strip()
				if not line or line.startswith('#') or '=' not in line:
					continue
				key, _, raw = line.partition('=')
				values[key.strip()] = raw.strip().strip('"').strip("'")
	except OSError:
		pass
	return values


def load_config(env_file=None):
	"""Окружение > .env.local. Возвращает готовый ArenaConfig."""
	if env_file is None:
		root = os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__)))))
		env_file = os.path.join(root, '.env.local')
	env = {}
	env.update(_parse_env_file(env_file))
	env.update({k: v for k, v in os.environ.items() if k.startswith('ARENA_')})
	return ArenaConfig(
		port=int(env.get('ARENA_PORT', '8080')),
		log_dir=env.get('ARENA_SNAPSHOT_DIR', ''),
		db_host=env.get('ARENA_DB_HOST', 'localhost'),
		db_user=env.get('ARENA_DB_USER', 'root'),
		db_pass=env.get('ARENA_DB_PASS', ''),
		db_name=env.get('ARENA_DB_NAME', 'l2jmobiusinterlude_dev'),
		build_id=env.get('ARENA_BUILD_ID', 'dev'),
		store_path=env.get('ARENA_STORE', os.path.join(os.path.dirname(os.path.dirname(
			os.path.dirname(os.path.dirname(os.path.abspath(__file__))))), 'dist', 'arena.db')),
		brain_url=env.get('ARENA_BRAIN_URL', 'http://localhost:5000'),
		llm_daily_budget=int(env.get('ARENA_LLM_BUDGET', '200')),
		card_scale=float(env.get('ARENA_CARD_SCALE', '1.0')),
		card_window_min=int(env.get('ARENA_CARD_WINDOW_MIN', '0')),  # отладка: окна в минутах
		shop_enabled=env.get('ARENA_SHOP_ENABLED', '1') not in ('0', 'false', 'no'),  # T-37: тумблер лавки
		spotlight_window_sec=int(env.get('ARENA_SPOTLIGHT_WINDOW_SEC', str(2 * 3600))),  # кап 1/бот/2ч
	)
