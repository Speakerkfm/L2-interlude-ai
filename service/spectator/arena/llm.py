"""LLM-клиент «Арены» (SP-1 T-18/T-19): «День любимца» через brain_service.

Дисциплина (429-история BOT-048/053): кэш на окно, дневной бюджет,
бэкофф на 429/5xx, деградация — нарратив заменяется списком событий.
brain не трогает мир: он только рассказывает про него.
"""

import json
import time
import urllib.error
import urllib.request

WINDOW_SECONDS = 3600  # окно «дня»: факты за час, свежий выпуск каждый час (желание владельца)
CACHE_STALE_AFTER = WINDOW_SECONDS  # кэш живёт до конца окна
_BACKOFF = (2.0, 8.0)  # экспоненциальный бэкофф, максимум две попытки


def window_key(now_ms=None):
	"""Ключ текущего 6-часового окна: нарратив и кэш привязаны к нему."""
	now_ms = now_ms or int(time.time() * 1000)
	return now_ms // (WINDOW_SECONDS * 1000)


def _facts_for_bot(state, bot_id):
	"""Факт-лист бота за окно: живые строки decisions + статусная дельта."""
	since_ms = int(time.time() * 1000) - WINDOW_SECONDS * 1000
	lines = []
	from .readers import decisions as decisions_reader
	rows = decisions_reader.tail_decisions(state.decisions_path, since_ms=since_ms, limit=4000, deep=True)
	for row in rows:
		if str(row.get('id')) != str(bot_id):
			continue
		lines.append('[%s] %s: %s' % (row.get('sim', ''), row.get('activity', ''), row.get('text', '')))
	dash, _ = state.dashboard()
	st = (dash or {}).get('botStatus', {}).get(str(bot_id)) or {}
	snap, _ = state.snapshot()
	bot = next((b for b in (snap or {}).get('bots', []) if b.get('id') == bot_id), None)
	header = []
	if bot:
		header.append('Name: %s, level %s.' % (bot.get('name'), bot.get('level')))
	if st:
		header.append('World rank: %s (moved %s places this hour). Dream: %s.' % (
			st.get('rank'), st.get('delta', 0), st.get('dream') or 'unknown'))
	return '\n'.join(header), lines


def _degraded(lines):
	"""Бюджет исчерпан или brain недоступен: только факты, без прозы."""
	if not lines:
		return 'В это окно мир не рассказал о нём ничего нового.'
	return 'День по фактам:\n\n' + '\n'.join('- ' + l for l in lines[:12])


def _call_brain(cfg, bot_name, body, timeout=60):
	"""POST /chat в режиме NARRATIVE. Возвращает текст или '' при отказе."""
	payload = body.encode('utf-8')
	last_error = None
	for delay in (0.0,) + _BACKOFF:
		if delay:
			time.sleep(delay)
		req = urllib.request.Request(
			cfg.brain_url.rstrip('/') + '/chat', data=payload, method='POST',
			headers={'Content-Type': 'text/plain; charset=utf-8',
			         'X-Mode': 'NARRATIVE', 'X-FPC': bot_name})
		try:
			with urllib.request.urlopen(req, timeout=timeout) as resp:
				return resp.read().decode('utf-8', 'replace').strip()
		except urllib.error.HTTPError as e:
			if e.code == 429 or 500 <= e.code < 600:
				last_error = e
				continue  # бэкофф и повтор
			return ''  # остальные коды не ретраим
		except (urllib.error.URLError, TimeoutError, OSError) as e:
			last_error = e
			continue
	return ''


def day_for_favorite(state, store, cfg, bot_id):
	"""Текст «Дня любимца» для карточки: кэш -> бюджет -> brain -> деградация.

	Возвращает {'text', 'cached', 'ts', 'next'}: ts — unix-секунды, когда текст
	составлен; next — unix-секунды конца окна, после которого выйдет новый выпуск.
	"""
	key = 'day:%s:%s' % (bot_id, window_key())
	next_release = (window_key() + 1) * WINDOW_SECONDS
	cached = store.llm_get(key, CACHE_STALE_AFTER)
	if cached is not None:
		text, created_at = cached
		return {'text': text, 'cached': True, 'ts': created_at, 'next': next_release}

	header, lines = _facts_for_bot(state, bot_id)
	body = header + '\n\nRecent events:\n' + ('\n'.join(lines) if lines else '(no events recorded this window)')

	if store.llm_count_today() >= cfg.llm_daily_budget:
		text = _degraded(lines)
	else:
		snap, _ = state.snapshot()
		bot = next((b for b in (snap or {}).get('bots', []) if b.get('id') == bot_id), None)
		name = (bot or {}).get('name') or ('bot %s' % bot_id)
		raw = _call_brain(cfg, name, body)
		store.llm_record_call()
		text = raw if raw else _degraded(lines)
	ts = int(time.time())
	store.llm_put(key, text)
	return {'text': text, 'cached': False, 'ts': ts, 'next': next_release}
