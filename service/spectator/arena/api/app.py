"""API v1 «Арены» (docs/spectator-architecture.md §9). SP-0: мир, лестница,
досье, кланы, лента, здоровье. Поллинг, без WebSocket (non-goal v1)."""

import os

from fastapi import FastAPI, HTTPException, Query
from fastapi.responses import FileResponse
from fastapi.staticfiles import StaticFiles

from ..domain.dossier import build_dossier
from ..domain.ladder import build_ladder
from ..events.contract import validate_batch
from ..readers import decisions as decisions_reader

_WEB_DIST = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(
	os.path.abspath(__file__)))), 'web', 'dist', 'index.html')


def create_app(state):
	app = FastAPI(title='Arena spectator', docs_url=None, redoc_url=None)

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
		return build_dossier(bot, status_map.get(str(bot_id)), char, items, clans_map)

	@app.get('/api/clans')
	def clans():
		snap, _ = state.snapshot()
		dash, _ = state.dashboard()
		if not snap:
			raise HTTPException(503, 'snapshot source blind')
		return {'rows': snap.get('clans', []), 'health': (dash or {}).get('clansHealth')}

	@app.get('/api/events')
	def events(since: int = Query(None), limit: int = Query(200, le=400)):
		rows = decisions_reader.tail_decisions(state.decisions_path, since_ms=since, limit=limit)
		events, rejects = validate_batch(rows, state.boot_id())
		if rejects:
			state.note_rejects(len(rejects))
		return {'events': events, 'n': len(events)}

	@app.get('/api/health')
	def health():
		return state.health()

	return app
