/* SPA «Арены»: hash-роутер, поллинг, монтирование вьюх.
   Данные — только из /api (архитектура §9), никакого состояния на клиенте. */
(function (U, V) {
	'use strict';

	var main = null, navEl = null, timerWorld = null, timerFeed = null;
	var currentRoute = null, feed = [], lastEventT = null;

	function api(path) {
		return fetch(path).then(function (r) {
			if (!r.ok) throw new Error(r.status);
			return r.json();
		});
	}

	function route() {
		var hash = (location.hash || '#/world').slice(2);
		var parts = hash.split('/');
		stopTimers();
		currentRoute = { view: parts[0] || 'world', arg: parts[1] || null };
		var active = { dossier: 'ladder', clan: 'clans' }[currentRoute.view] || currentRoute.view;
		[].forEach.call(navEl.querySelectorAll('button'), function (b) {
			b.classList.toggle('on', b.dataset.view === active);
		});
		if (currentRoute.view === 'world') renderWorld(true);
		else if (currentRoute.view === 'ladder') renderLadder(currentRoute.arg || 'B');
		else if (currentRoute.view === 'dossier') renderDossier(currentRoute.arg);
		else if (currentRoute.view === 'clans') renderClans();
		else if (currentRoute.view === 'clan') renderClan(currentRoute.arg);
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
			main.innerHTML = V.dossier(d);
		}).catch(err);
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
		[].forEach.call(navEl.querySelectorAll('button'), function (b) {
			b.onclick = function () { go(b.dataset.go); };
		});
		window.addEventListener('hashchange', route);
		route();
		healthBadge();
		setInterval(healthBadge, 30000);
	});
})(window.AU, window.SVV);
