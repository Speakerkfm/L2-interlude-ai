/* SPA «Арены»: hash-роутер, поллинг, монтирование вьюх.
   Данные — только из /api (архитектура §9), никакого состояния на клиенте. */
(function (U, V) {
	'use strict';

	var main = null, navEl = null, timerWorld = null, timerFeed = null;
	var currentRoute = null, feed = [], lastEventT = null;
	var me = null; // {login, balance, favorites} или null

	function api(method, path, body) {
		if (method && typeof method === 'string' && arguments.length === 1) { path = method; method = null; }
		var opts = method ? { method: method, headers: { 'Content-Type': 'application/json' },
			body: JSON.stringify(body || {}) } : {};
		return fetch(path, opts).then(function (r) {
			if (!r.ok) {
				var e = new Error(r.status);
				e.status = r.status;
				return r.json().catch(function () { return {}; }).then(function (j) {
					e.msg = j.detail || ('HTTP ' + r.status);
					throw e;
				});
			}
			return r.json();
		});
	}

	function route() {
		var hash = (location.hash || '#/world').slice(2);
		var parts = hash.split('/');
		stopTimers();
		currentRoute = { view: parts[0] || 'world', arg: parts[1] || null };
		var active = { dossier: 'ladder', clan: 'clans', login: 'stable', register: 'stable' }[currentRoute.view] || currentRoute.view;
		[].forEach.call(navEl.querySelectorAll('button'), function (b) {
			b.classList.toggle('on', b.dataset.view === active);
		});
		if (currentRoute.view === 'world') renderWorld(true);
		else if (currentRoute.view === 'ladder') renderLadder(currentRoute.arg || 'B');
		else if (currentRoute.view === 'dossier') renderDossier(currentRoute.arg);
		else if (currentRoute.view === 'clans') renderClans();
		else if (currentRoute.view === 'clan') renderClan(currentRoute.arg);
		else if (currentRoute.view === 'stable') renderStable();
		else if (currentRoute.view === 'login') { main.innerHTML = V.auth('login'); bindAuth('login'); }
		else if (currentRoute.view === 'register') { main.innerHTML = V.auth('register'); bindAuth('register'); }
		else if (currentRoute.view === 'soon') renderSoon(currentRoute.arg);
	}

	function stopTimers() {
		if (timerWorld) { clearInterval(timerWorld); timerWorld = null; }
		if (timerFeed) { clearInterval(timerFeed); timerFeed = null; }
	}

	function renderWorld(withFeed) {
		main.innerHTML = '<p class="muted">Читаем мир…</p>';
		api('/api/world').then(function (w) {
			main.innerHTML = V.world(w, feed);
			if (!document.querySelector('.ticker .tick')) loadFeed();
			if (!timerWorld) timerWorld = setInterval(function () { renderWorld(false); }, 10000);
		}).catch(err);
		if (!timerFeed) timerFeed = setInterval(loadFeed, 10000);
	}

	function loadFeed() {
		var url = '/api/events?limit=30' + (lastEventT ? '&since=' + lastEventT : '');
		api(url).then(function (r) {
			if (r.events.length) {
				feed = feed.concat(r.events).slice(-60);
				lastEventT = r.events[r.events.length - 1].t;
				var box = document.querySelector('.ticker');
				if (box) box.innerHTML = V.world({ bootEvents: {} }, feed).match(/<div class="ticker">([\s\S]*)<\/div>/)[1];
			}
		}).catch(function () {});
	}

	function renderLadder(grade) {
		main.innerHTML = '<p class="muted">Считаем места…</p>';
		api('/api/ladder?grade=' + encodeURIComponent(grade)).then(function (data) {
			main.innerHTML = V.ladder(data, grade);
			[].forEach.call(main.querySelectorAll('[data-grade]'), function (b) {
				b.onclick = function () { go('#/ladder/' + b.dataset.grade); };
			});
			[].forEach.call(main.querySelectorAll('tr[data-bot]'), function (tr) {
				tr.onclick = function () { go('#/dossier/' + tr.dataset.bot); };
			});
		}).catch(err);
	}

	function renderDossier(id) {
		main.innerHTML = '<p class="muted">Открываем личное дело…</p>';
		api('/api/bots/' + id).then(function (d) {
			var fav = me && me.favorites && me.favorites.indexOf(Number(id)) >= 0;
			main.innerHTML = V.dossier(d, fav);
			var btn = document.getElementById('favToggle');
			if (btn) btn.onclick = function () { toggleFavorite(Number(id)); };
		}).catch(err);
	}

	function toggleFavorite(botId) {
		if (!me) { go('#/login'); return; }
		var on = document.getElementById('favToggle').dataset.on === '1';
		var call = on ? api('DELETE', '/api/me/favorites/' + botId) : api('POST', '/api/me/favorites', { botId: botId });
		call.then(function () { return api('/api/me'); }).then(function (m) {
			me = m;
			renderDossier(String(botId));
		}).catch(function (e) {
			var btn = document.getElementById('favToggle');
			if (btn && e && e.msg) { btn.textContent = e.msg; }
		});
	}

	function renderClans() {
		main.innerHTML = '<p class="muted">Читаем кланы…</p>';
		api('/api/clans').then(function (data) {
			main.innerHTML = V.clans(data);
			[].forEach.call(main.querySelectorAll('.clan-row'), function (r) {
				r.onclick = function () { go('#/clan/' + encodeURIComponent(r.dataset.clan)); };
			});
		}).catch(err);
	}

	function renderClan(name) {
		main.innerHTML = '<p class="muted">Открываем клан…</p>';
		api('/api/clans').then(function (data) {
			main.innerHTML = V.clan(data, decodeURIComponent(name || ''));
		}).catch(err);
	}

	function bindAuth(mode) {
		var btn = document.getElementById('authGo');
		if (!btn) return;
		btn.onclick = function () {
			var login = document.getElementById('authLogin').value.trim();
			var pass = document.getElementById('authPass').value;
			api('POST', '/api/auth/' + mode, { login: login, password: pass }).then(function (r) {
				return api('/api/me').then(function (m) {
					me = m;
					updateAuthNav();
					go('#/stable');
				});
			}).catch(function (e) {
				main.innerHTML = V.auth(mode, e.msg || 'не получилось');
				bindAuth(mode);
			});
		};
	}

	function updateAuthNav() {
		var b = document.getElementById('navAuth');
		if (b) {
			b.textContent = me ? 'Стабель' : 'Вход';
			b.dataset.go = me ? '#/stable' : '#/login';
			b.dataset.view = 'stable';
		}
	}

	function renderStable() {
		if (!me) { go('#/login'); return; }
		main.innerHTML = '<p class="muted">Читаем стойло…</p>';
		api('/api/me/favorites/cards').then(function (data) {
			main.innerHTML = V.stable(data, me);
			[].forEach.call(main.querySelectorAll('[data-unfav]'), function (b) {
				b.onclick = function () {
					api('DELETE', '/api/me/favorites/' + b.dataset.unfav).then(function () { renderStable(); });
				};
			});
			loadFavoriteDays();
		}).catch(err);
	}

	function loadFavoriteDays() {
		[].forEach.call(main.querySelectorAll('[data-day]'), function (slot) {
			api('/api/me/favorites/day/' + slot.dataset.day).then(function (d) {
				slot.innerHTML = d.cached ? '<span class="muted">из свитка хроникёра</span><br>' + d.text : d.text;
			}).catch(function (e) {
				slot.innerHTML = '<span class="muted">' + U.esc(e.msg || 'день не читается') + '</span>';
			});
		});
	}
	function renderSoon(arg) {
		var notes = {
			favorites: 'Скоро: SP-1 — подпишитесь на любимцев и следите за их судьбой.',
			cards: 'Скоро: SP-2 — карты предсказаний: простые вопросы о мире, награды за верные ответы.',
			shop: 'Скоро: SP-4 — лавка патрона: «Прожектор» для любимца.',
		};
		var titles = { favorites: 'Любимцы', cards: 'Карты', shop: 'Лавка' };
		main.innerHTML = V.soon(titles[arg] || 'Скоро', notes[arg] || '');
	}

	function err() {
		main.innerHTML = '<p class="err">Мир недоступен. Проверьте /api/health.</p>';
	}

	function go(hash) { location.hash = hash; }

	function healthBadge() {
		api('/api/health').then(function (h) {
			var ok = h.canary && h.canary.ok && h.age.snapshot != null && h.age.snapshot < 60;
			var el = document.getElementById('pulse');
			if (el) {
				el.className = 'pulse ' + (ok ? 'ok' : 'bad');
				el.title = 'Арена: сборы свежие' + (ok ? '' : ' — источник отстаёт');
			}
		}).catch(function () {
			var el = document.getElementById('pulse');
			if (el) { el.className = 'pulse bad'; }
		});
	}

	document.addEventListener('DOMContentLoaded', function () {
		main = document.getElementById('main');
		navEl = document.querySelector('nav');
		api('/assets/items.json').then(function (m) { U.setItems(m); }).catch(function () {});
		api('/api/me').then(function (m) { me = m; }).catch(function () {}).then(updateAuthNav);
		[].forEach.call(navEl.querySelectorAll('button'), function (b) {
			b.onclick = function () { go(b.dataset.go); };
		});
		window.addEventListener('hashchange', route);
		route();
		healthBadge();
		setInterval(healthBadge, 30000);
	});
})(window.AU, window.SVV);
