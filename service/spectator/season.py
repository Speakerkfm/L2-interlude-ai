"""CLI сезонов (SP-5/T-25/T-40) — инструмент владельца.

    python -m service.spectator.season open "Весна Гирана"
    python -m service.spectator.season close
    python -m service.spectator.season list

open  — фиксирует снапшот лестницы; одновременно жив только один сезон.
close — финальный снапшот, автозачёт всех карт (evidence на каждый ответ),
        резюме сезона (LLM, один вызов, с деградацией в факты), лидерборд
        знатоков и сброс валюты компенсирующей записью в ledger.
"""

import json
import sys


def _wire():
	import os
	sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))))
	from service.spectator.arena.config import load_config
	from service.spectator.arena.state import AppState
	from service.spectator.arena.store import Store
	cfg = load_config()
	return AppState(cfg), Store(cfg.store_path)


def _enchant_max(dash):
	hist = (dash or {}).get('enchantHist') or {}
	try:
		return max(int(k) for k in hist.keys())
	except ValueError:
		return 0


def _open(store, name):
	state, _ = _wire()
	snap, _ = state.snapshot()
	dash, _ = state.dashboard()
	from service.spectator.arena.domain.season import season_meta
	season_id, err = store.open_season(name, json.dumps(season_meta(snap, dash), ensure_ascii=False))
	if err:
		print('ОТКАЗ: %s' % err)
		return 1
	print('Сезон #%d «%s» открыт: снапшот лестницы зафиксирован.' % (season_id, name))
	return 0


def _close(store):
	from service.spectator.arena.domain import season as season_domain
	state, _ = _wire()
	current = store.current_season()
	if not current:
		print('ОТКАЗ: открытого сезона нет.')
		return 1
	snap, _ = state.snapshot()
	dash, _ = state.dashboard()
	open_meta = season_domain.parse_meta(store.season(current['id'])['ladder_open'])
	close_meta = season_meta(snap, dash)
	enchant_max = _enchant_max(dash)

	# автозачёт карт (T-40): без ручных правок, evidence на каждый ответ
	resolved, paid = 0, 0
	for card in store.open_season_cards(current['id']):
		questions = store.season_questions(card['id'])
		results, payout = season_domain.resolve_season_card(questions, open_meta, close_meta, enchant_max)
		if store.finish_season_card(card['id'], payout, results):
			resolved += 1
			paid += payout
			print('  карта #%d (юзер %d): +%d монет' % (card['id'], card['user_id'], payout))

	# резюме: один LLM-вызов на сезон, деградация в факты (429-дисциплина)
	resume = _season_resume(store, state, season_domain, open_meta, close_meta)
	store.close_season(current['id'], json.dumps(close_meta, ensure_ascii=False), resume)

	# сброс валюты компенсирующей записью (T-40): стартовый капитал всем
	from service.spectator.arena.store import START_BALANCE
	with store.db() as cur:
		users = cur.execute('SELECT id, login FROM users').fetchall()
	for uid, login in users:
		delta = START_BALANCE - store.balance(uid)
		if delta:
			store.grant(uid, 'season_reset', delta, 'сброс валюты в конце сезона')
	print('Сезон #%d закрыт: карт зачтено %d, выплачено %d, валюта сброшена (%d юзеров).'
	      % (current['id'], resolved, paid, len(users)))
	for row in store.season_leaderboard():
		print('  знаток: %s — %d монет' % (row['login'], row['total']))
	return 0


def _season_resume(store, state, season_domain, open_meta, close_meta):
	facts = season_domain.season_facts(open_meta, close_meta)
	from service.spectator.arena import llm
	try:
		if store.llm_count_today() < state.cfg.llm_daily_budget:
			body = 'Season summary. Facts:\n' + '\n'.join('- ' + f for f in facts)
			raw = llm._call_brain(state.cfg, 'Арена', body)
			if raw:
				return raw
	except Exception:  # noqa: BLE001 — резюме не должно ронять закрытие сезона
		pass
	return 'Сезон по фактам:\n' + '\n'.join('- ' + f for f in facts)


def _list(store):
	rows = []
	with store.db() as cur:
		rows = cur.execute('SELECT id, name, opened_at, closed_at FROM seasons ORDER BY id').fetchall()
	if not rows:
		print('Сезонов ещё не было.')
	for r in rows:
		print('  #%d «%s» открыт %s%s' % (r[0], r[1], r[2], ', закрыт %s' % r[3] if r[3] else ' — жив'))
	return 0


def main():
	if len(sys.argv) < 2 or sys.argv[1] not in ('open', 'close', 'list'):
		print(__doc__)
		return 2
	_, store = _wire()
	if sys.argv[1] == 'open':
		name = ' '.join(sys.argv[2:]).strip() or 'Сезон %d' % (int(__import__('time').time()) // 86400)
		return _open(store, name)
	if sys.argv[1] == 'close':
		return _close(store)
	return _list(store)


if __name__ == '__main__':
	sys.exit(main())
