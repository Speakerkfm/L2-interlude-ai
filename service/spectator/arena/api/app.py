"""API v1 «Арены» (docs/spectator-architecture.md §9). SP-0: мир, лестница,
досье, кланы, лента, здоровье. SP-1: аккаунты, любимцы, баланс. Поллинг."""

import os
import re
import time

from fastapi import FastAPI, HTTPException, Query, Request, Response
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

from ..domain.dossier import build_dossier
from ..domain.grades import grade_of as _grade_for_level
from ..domain.ladder import build_ladder
from ..events.contract import validate_batch
from ..events.feed import dossier_feed
from ..readers import decisions as decisions_reader

_WEB_DIST = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
	os.path.abspath(__file__)))), 'web', 'dist', 'index.html')


_LOGIN_RE = re.compile(r'^[a-zA-Z0-9_-]{3,24}$')
_LOGIN_WINDOW = 10  # секунд
_LOGIN_MAX = 10  # попыток на окно с одного клиента: дешёвая защита от брутфорса


def create_app(state, store):
	app = FastAPI(title='Arena spectator', docs_url=None, redoc_url=None)
	login_attempts = {}

	def _rate_limited(client):
		now = time.time()
		hits = [t for t in login_attempts.get(client, []) if now - t < _LOGIN_WINDOW]
		login_attempts[client] = hits + [now]
		return len(hits) >= _LOGIN_MAX

	def _set_session_cookie(response, token):
		response.set_cookie('arena_session', token, httponly=True, samesite='lax',
		                    max_age=14 * 86400)

	def _user(request):
		return store.user_for_token(request.cookies.get('arena_session'))

	_assets = os.path.join(os.path.dirname(_WEB_DIST), '..', 'assets')
	if os.path.isdir(_assets):
		app.mount('/assets', StaticFiles(directory=_assets), name='assets')

	@app.get('/')
	def index():
		if os.path.isfile(_WEB_DIST):
			return FileResponse(_WEB_DIST)
		return {'service': 'arena', 'build': state.cfg.build_id, 'note': 'web not built',
		        'api': ['/api/world', '/api/ladder', '/api/bots/{id}',
		                '/api/clans', '/api/events', '/api/health']}

	@app.get('/api/world')
	def world():
		dash, age = state.dashboard()
		snap, _ = state.snapshot()
		if not dash:
			raise HTTPException(503, 'dashboard source blind')
		name_to_id = {b.get('name'): b.get('id') for b in (snap or {}).get('bots', [])}
		id_to_name = {b.get('id'): b.get('name') for b in (snap or {}).get('bots', [])}
		race = dict(dash.get('statusRace') or {})
		# Место в мире — движковая правда (Java StatusRace M54, botStatus);
		# python-индекс 069 остаётся поставщиком gini/mobility, но его top
		# в UI не показываем: две лестницы врут друг на друга (ревью владельца).
		engine_top = []
		for bid, st in (dash.get('botStatus') or {}).items():
			if st.get('rank') is None:
				continue
			engine_top.append({'id': int(bid), 'name': id_to_name.get(int(bid), bid),
			                   'rank': st['rank'], 'score': st.get('score')})
		engine_top.sort(key=lambda t: t['rank'])
		race['top'] = engine_top[:10]
		return {
			'stamp': dash.get('stamp'),
			'pvp24': dash.get('pvpKills24'),
			'pk24': dash.get('pkKills24'),
			'crowns': dash.get('crowns', []),
			'statusRace': race,
			'bootEvents': dash.get('bootEvents'),
			'worldHealth': dash.get('worldHealth'),
			'clansHealth': dash.get('clansHealth'),
			'events': dash.get('events', [])[:30],
			'kills': dash.get('kills', [])[:60],
		}

	@app.get('/api/ladder')
	def ladder(grade: str = Query(None), sort: str = Query('score')):
		# «Общий» — вся лестница без грейд-фильтра (мир как он есть)
		if grade == 'all':
			grade = None
		snap, _ = state.snapshot()
		dash, _ = state.dashboard()
		if not snap:
			raise HTTPException(503, 'snapshot source blind')
		status_map = dash.get('botStatus', {}) if dash else {}
		result = build_ladder(snap.get('bots', []), status_map, grade=grade, sort=sort)
		result['writtenAt'] = snap.get('writtenAt')
		return result

	@app.get('/api/bots/{bot_id}')
	def bot(bot_id: int):
		snap, _ = state.snapshot()
		dash, _ = state.dashboard()
		if not snap:
			raise HTTPException(503, 'snapshot source blind')
		bot = next((b for b in snap.get('bots', []) if b.get('id') == bot_id), None)
		if bot is None:
			raise HTTPException(404, 'bot not found')
		status_map = dash.get('botStatus', {}) if dash else {}
		clans_map = {c['id']: c for c in snap.get('clans', [])}
		char = state.char(bot_id)
		items = state.items(char['charId']) if char else None
		result = build_dossier(bot, status_map.get(str(bot_id)), char, items, clans_map)
		# Лента досье: события самого бота из журнала решений (не глобальный тикер,
		# который для одного бота почти всегда пуст). Драма (киллы, смерти, PK,
		# заточка, сломы, боссы, мечты) гарантированно в кадре и сверху — рутина
		# движка (5-10 строк в минуту) не выталкивает её за кап (урок Draomir).
		rows = decisions_reader.tail_decisions(state.decisions_path, limit=400, subject=bot_id, deep=True)
		own_events, rejects = validate_batch(rows, state.boot_id())
		if rejects:
			state.note_rejects(len(rejects))
		result['events'] = dossier_feed(own_events)
		return result

	@app.get('/api/clans')
	def clans():
		snap, _ = state.snapshot()
		dash, _ = state.dashboard()
		if not snap:
			raise HTTPException(503, 'snapshot source blind')
		return {'rows': snap.get('clans', []), 'health': (dash or {}).get('clansHealth')}

	@app.get('/api/events')
	def events(since: int = Query(None), limit: int = Query(200, le=400), bot: int = Query(None)):
		rows = decisions_reader.tail_decisions(state.decisions_path, since_ms=since, limit=limit, subject=bot)
		events, rejects = validate_batch(rows, state.boot_id())
		if rejects:
			state.note_rejects(len(rejects))
		return {'events': events, 'n': len(events)}

	@app.get('/api/health')
	def health():
		health = state.health()
		health['store'] = os.path.basename(state.cfg.store_path)
		# T-37 guard «паразит не рулит»: три несущие метрики мира видны всегда —
		# дары против них сравнивает владелец (качественный вердикт, не автоглушение).
		dash, _ = state.dashboard()
		snap, _ = state.snapshot()
		health['guard'] = {
			'gini': ((dash or {}).get('statusRace') or {}).get('gini'),
			'maxClanLevel': max((c.get('level') or 0 for c in (snap or {}).get('clans', [])), default=None),
			'pvp24': (dash or {}).get('pvpKills24'),
		}
		return health

	# -- SP-1: аккаунты, любимцы, баланс -------------------------------------

	@app.post('/api/auth/register')
	def register(body: dict, response: Response):
		login, password = (body or {}).get('login'), (body or {}).get('password')
		if not login or not _LOGIN_RE.match(str(login)):
			raise HTTPException(422, 'логин: 3-24 символа, латиница/цифры/_-')
		if not password or len(str(password)) < 4:
			raise HTTPException(422, 'пароль: минимум 4 символа')
		user_id = store.register(str(login), str(password))
		if user_id is None:
			raise HTTPException(409, 'логин уже занят')
		token = store.create_session(user_id)
		_set_session_cookie(response, token)
		return {'ok': True, 'login': str(login), 'balance': store.balance(user_id)}

	@app.post('/api/auth/login')
	def login(body: dict, request: Request, response: Response):
		client = request.client.host if request.client else '?'
		if _rate_limited(client):
			raise HTTPException(429, 'слишком много попыток, подождите немного')
		login, password = (body or {}).get('login'), (body or {}).get('password')
		user_id = store.verify(str(login or ''), str(password or ''))
		if user_id is None:
			raise HTTPException(401, 'неверный логин или пароль')
		token = store.create_session(user_id)
		_set_session_cookie(response, token)
		return {'ok': True, 'login': str(login), 'balance': store.balance(user_id)}

	@app.post('/api/auth/logout')
	def logout(request: Request, response: Response):
		token = request.cookies.get('arena_session')
		if token:
			store.drop_session(token)
		response.delete_cookie('arena_session')
		return {'ok': True}

	@app.get('/api/me')
	def me(request: Request):
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		with store.db() as cur:
			login = cur.execute('SELECT login FROM users WHERE id=?', (user_id,)).fetchone()[0]
		return {'login': login, 'balance': store.balance(user_id),
		        'favorites': store.favorites(user_id)}

	@app.post('/api/me/favorites')
	def add_favorite(body: dict, request: Request):
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		bot_id = (body or {}).get('botId')
		if not isinstance(bot_id, int):
			raise HTTPException(422, 'botId обязателен')
		snap, _ = state.snapshot()
		if not any(b.get('id') == bot_id for b in (snap or {}).get('bots', [])):
			raise HTTPException(404, 'бот не найден в мире')
		ok, reason = store.add_favorite(user_id, bot_id)
		if not ok:
			raise HTTPException(409, reason)
		return {'ok': True, 'favorites': store.favorites(user_id)}

	@app.delete('/api/me/favorites/{bot_id}')
	def del_favorite(bot_id: int, request: Request):
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		store.remove_favorite(user_id, bot_id)
		return {'ok': True, 'favorites': store.favorites(user_id)}

	@app.get('/api/me/favorites/day/{bot_id}')
	def favorite_day(bot_id: int, request: Request):
		"""«День любимца» (T-19): кэш окна -> бюджет -> brain -> деградация."""
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		if bot_id not in store.favorites(user_id):
			raise HTTPException(404, 'бот не в стойле')
		from .. import llm
		day = llm.day_for_favorite(state, store, state.cfg, bot_id)
		return {'text': day['text'], 'cached': day['cached'],
		        'ts': day['ts'], 'next': day['next'],
		        'llmToday': store.llm_count_today(), 'budget': state.cfg.llm_daily_budget}

	# -- SP-2: карты предсказаний ---------------------------------------------

	@app.get('/api/cards')
	def cards_view(request: Request):
		"""Текущее окно юзера + ленивый резолв дозревших карт."""
		from ..domain import cards as cards_domain
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		now_ms = int(time.time() * 1000)
		alive, reason = cards_domain.world_alive(state)
		current, upcoming = [], []
		name_index = {}
		if alive:
			snap, _ = state.snapshot()
			dash, _ = state.dashboard()
			name_index = {b.get('name'): b.get('id') for b in snap.get('bots', []) if b.get('name')}
			favorites = store.favorites(user_id)
			journal = decisions_reader.tail_decisions(state.decisions_path, limit=600)
			for cadence in cards_domain.DEFAULT_USER_CADENCES:
				scale = cards_domain.effective_scale(state.cfg, cadence)
				slot, opens_at, closes_at = cards_domain.slot_window(cadence, now_ms, scale)
				boot = state.boot_id()
				card = store.card_by_slot(user_id, cadence, slot, boot)
				if card is None:
					card_id, _ = store.ensure_card(user_id, cadence, slot, boot, opens_at, closes_at)
					card = store.card(card_id)
					questions = cards_domain.build_questions(store, snap, dash, favorites, journal)
					if len(questions) < 5:
						# вырожденный снимок (WBS T-28): окно меньше нормы, с пометкой
						card['degenerate'] = True
					for q in questions:
						store.add_question(card_id, q['template_id'], q['subject'], q['text'],
						                   q['options'], q['odds'], q['evidence_kind'], q['evidence_hint'])
				current.append(_card_payload(card))
		# ленивый резолв: дозревшие и умершие бутом карты уходят в зачёт
		history = []
		for card in store.user_cards(user_id, limit=10):
			if card['status'] in ('open', 'submitted'):
				cards_domain.resolve_card(state, store, card, now_ms,
					cards_domain.effective_scale(state.cfg, card['cadence']))
				card = store.card(card['id'])
			history.append(_card_payload(card, with_questions=False))
		upcoming = _upcoming_windows(cards_domain, now_ms, alive)
		return {'alive': alive, 'reason': '' if alive else reason,
		        'current': current, 'history': history[:6], 'upcoming': upcoming,
		        'nameIndex': name_index,
		        'cap': {'daily': cards_domain.DAILY_PAYOUT_CAP,
		                'spent': store.today_payouts(user_id)}}

	@app.post('/api/cards/{card_id}/answers')
	def card_answers(card_id: int, body: dict, request: Request):
		"""Один заход (T-29): дубль-сабмит 409, кэф уже впаян в вопросы."""
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		card = store.card(card_id)
		if not card or card['user_id'] != user_id:
			raise HTTPException(404, 'карта не найдена')
		answers = (body or {}).get('answers')
		if not isinstance(answers, dict) or not answers:
			raise HTTPException(422, 'answers: {questionId: вариант}')
		try:
			parsed = {int(k): int(v) for k, v in answers.items()}
		except (TypeError, ValueError):
			raise HTTPException(422, 'answers: целые id и варианты')
		ok, reason = store.submit_answers(card_id, parsed)
		if not ok:
			raise HTTPException(409, reason)
		return {'ok': True}

	def _card_payload(card, with_questions=True):
		data = dict(card)
		if with_questions:
			data['questions'] = store.questions(card['id'])
		return data

	def _upcoming_windows(domain, now_ms, alive):
		out = []
		for cadence, name in domain.CADENCES.items():
			scale = domain.effective_scale(state.cfg, cadence)
			slot, opens_at, closes_at = domain.slot_window(cadence, now_ms, scale)
			out.append({'cadence': cadence, 'name': name,
			            'opensAt': (slot + 1) * int(cadence * 3600 * 1000 / scale),
			            'inUserPlan': cadence in domain.DEFAULT_USER_CADENCES})
		return out

	# -- SP-4: Лавка даров — «Прожектор» (T-34) -------------------------------

	def _sanitize_spotlight(raw):
		"""Движковое правило LivingSpotlight.sanitize: control-символы вон,
		концы обрезаны, 1..80. None — отказаться, не резать."""
		import unicodedata
		text = ''.join(ch for ch in str(raw or '') if unicodedata.category(ch) != 'Cc').strip()
		return text if 1 <= len(text) <= 80 else None

	def _resolve_gift_statuses(boot):
		"""Ленивый зачёт даров: чужой бут гасит очередь с возвратом монет,
		decisions-журнал приносит delivered/expired (T-34: queued → финал)."""
		for gift_id in store.stale_queued_gifts(boot):
			store.gift_status_set(gift_id, 'expired', refund=True)
		queued = store.queued_gifts(boot)
		if not queued:
			return
		rows = decisions_reader.tail_decisions(state.decisions_path, limit=3000)
		for gift in queued:
			for row in rows:
				if str(row.get('id')) != str(gift['bot_id']):
					continue
				text = row.get('text') or ''
				if text == 'Spotlight delivered: ' + gift['text']:
					store.gift_status_set(gift['id'], 'delivered')
					break
				if text.startswith('Spotlight expired'):
					store.gift_status_set(gift['id'], 'expired', refund=True)
					break

	@app.get('/api/shop')
	def shop_view(request: Request):
		"""Каталог v1 + история даров юзера со свежими статусами."""
		from ..store import SPOTLIGHT_PRICE
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		boot = state.boot_id()
		if boot:
			_resolve_gift_statuses(boot)
		return {'enabled': state.cfg.shop_enabled,
		        'price': SPOTLIGHT_PRICE,
		        'windowSec': state.cfg.spotlight_window_sec,
		        'balance': store.balance(user_id),
		        'gifts': store.user_gifts(user_id)}

	@app.post('/api/shop/spotlight')
	def shop_spotlight(body: dict, request: Request):
		"""Покупка Прожектора: валидации → монеты → очередь → движковый файл."""
		from .. import requests as requests_writer
		from ..domain import cards as cards_domain
		from ..store import SPOTLIGHT_PRICE
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		if not state.cfg.shop_enabled:
			raise HTTPException(503, 'лавка закрыта (ARENA_SHOP_ENABLED)')
		alive, reason = cards_domain.world_alive(state)
		if not alive:
			raise HTTPException(503, 'мир отдыхает: ' + reason)
		bot_id = (body or {}).get('botId')
		text = _sanitize_spotlight((body or {}).get('text'))
		if not isinstance(bot_id, int) or text is None:
			raise HTTPException(422, 'botId обязателен, текст 1-80 символов')
		snap, _ = state.snapshot()
		bot = next((b for b in (snap or {}).get('bots', []) if b.get('id') == bot_id), None)
		if not bot:
			raise HTTPException(404, 'бота нет в мире')
		if store.balance(user_id) < SPOTLIGHT_PRICE:
			raise HTTPException(402, 'не хватает монет')
		if not store.spotlight_cap_ok(bot_id, state.cfg.spotlight_window_sec):
			raise HTTPException(429, 'у этого бота уже есть Прожектор в этом окне')
		boot = state.boot_id()
		gift_id = store.add_gift(user_id, bot_id, 'spotlight', text, boot)
		requests_writer.add_shouts(state.cfg, [{'id': bot_id, 'name': bot.get('name'), 'text': text}])
		return {'ok': True, 'giftId': gift_id, 'balance': store.balance(user_id)}

	# -- SP-5: сезонная карта компендиума (T-39) -------------------------------

	@app.get('/api/season')
	def season_view(request: Request):
		"""Открытый сезон + карта юзера (создаётся лениво, одна на сезон)."""
		from ..domain import season as season_domain
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		current = store.current_season()
		if not current:
			return {'season': None, 'card': None}
		card = store.season_card_for(current['id'], user_id)
		questions = store.season_questions(card['id']) if card['status'] == 'open' else []
		if card['status'] == 'open' and not questions:
			# первая визит-генерация: старт-против-финала + три любимцевых
			snap, _ = state.snapshot()
			dash, _ = state.dashboard()
			open_meta = season_domain.parse_meta(store.season(current['id'])['ladder_open'])
			built = season_domain.build_season_questions(store, snap, dash, open_meta, store.favorites(user_id))
			for q in built:
				store.add_season_question(card['id'], q['template_id'], q['subject'], q['text'], q['options'], q['odds'])
			questions = store.season_questions(card['id'])
		card['questions'] = questions
		return {'season': current, 'card': card}

	@app.post('/api/season/answers')
	def season_answers(body: dict, request: Request):
		"""Один заход на сезон: после отправки карта не меняется до закрытия."""
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		current = store.current_season()
		if not current:
			raise HTTPException(409, 'сезон уже закрыт')
		card = store.season_card_for(current['id'], user_id)
		if card['status'] != 'open':
			raise HTTPException(409, 'ответы уже приняты')
		answers = (body or {}).get('answers')
		if not isinstance(answers, dict) or not answers:
			raise HTTPException(422, 'answers: {questionId: вариант}')
		try:
			parsed = {int(k): int(v) for k, v in answers.items()}
		except (TypeError, ValueError):
			raise HTTPException(422, 'answers: целые id и варианты')
		ok, reason = store.submit_season_answers(card['id'], parsed)
		if not ok:
			raise HTTPException(409, reason)
		return {'ok': True}

	@app.get('/api/me/favorites/cards')
	def favorite_cards(request: Request):
		"""Стабиль: карточки любимцев на живых данных + счётчик новых событий."""
		user_id = _user(request)
		if user_id is None:
			raise HTTPException(401, 'нет сессии')
		ids = store.favorites(user_id)
		snap, _ = state.snapshot()
		dash, _ = state.dashboard()
		bots = {b['id']: b for b in (snap or {}).get('bots', [])}
		status_map = (dash or {}).get('botStatus', {})
		cards = []
		for bot_id in ids:
			bot = bots.get(bot_id)
			st = status_map.get(str(bot_id)) or {}
			if not bot:
				cards.append({'id': bot_id, 'left': True})
				continue
			cards.append({
				'id': bot_id, 'name': bot.get('name'), 'level': bot.get('level'),
				'grade': st.get('grade') or _grade_for_level(bot.get('level')),
				'rank': st.get('rank'), 'delta': st.get('delta'), 'score': st.get('score'),
				'title': st.get('title'), 'dream': st.get('dream'), 'left': False,
			})
		return {'cards': cards, 'balance': store.balance(user_id)}

	return app
