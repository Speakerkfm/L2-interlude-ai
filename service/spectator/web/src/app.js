/* SPA «Арены»: hash-роутер, поллинг, монтирование вьюх.
   Данные — только из /api (архитектура §9), никакого состояния на клиенте.
   Хром каркаса (рельс, live-pill, кошелёк, футер-тикер) — T-20.5. */
(function (U, V) {
	'use strict';

	var main = null, navEl = null, timerWorld = null, timerFeed = null, timerCards = null;
	var currentRoute = null, feed = [], lastEventT = null;
	var me = null; // {login, balance, favorites} или null
	var ladderUi = { sort: 'place', q: '', mine: false, crowned: false };
	var ladderData = null; // кеш ответа /api/ladder текущего грейда

	var TITLES = {
		world: 'Мир сейчас', ladder: 'Лестница мира', clans: 'Кланы мира',
		clan: 'Кланы мира', stable: 'Любимцы', login: 'Вход',
		register: 'Регистрация', dossier: 'Личное дело',
		cards: 'Предсказания', shop: 'Лавка даров', favorites: 'Любимцы'
	};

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

	function setTitle(view, arg) {
		var el = document.getElementById('viewTitle');
		if (el) el.textContent = TITLES[view] || 'Арена';
	}

	function route() {
		var hash = (location.hash || '#/world').slice(2);
		var parts = hash.split('/');
		stopTimers();
		currentRoute = { view: parts[0] || 'world', arg: parts[1] || null };
		var active = { dossier: 'ladder', clan: 'clans', login: 'stable', register: 'stable' }[currentRoute.view] || currentRoute.view;
		[].forEach.call(navEl.querySelectorAll('button'), function (b) {
			b.classList.toggle('active', b.dataset.view === active);
		});
		setTitle(currentRoute.view, currentRoute.arg);
		if (currentRoute.view === 'world') renderWorld(true);
		else if (currentRoute.view === 'ladder') renderLadder(currentRoute.arg || 'B');
		else if (currentRoute.view === 'dossier') renderDossier(currentRoute.arg);
		else if (currentRoute.view === 'clans') renderClans();
		else if (currentRoute.view === 'clan') renderClan(decodeURIComponent(currentRoute.arg || ''));
		else if (currentRoute.view === 'stable') renderStable();
		else if (currentRoute.view === 'login') { main.innerHTML = V.auth('login'); bindAuth('login'); }
		else if (currentRoute.view === 'register') { main.innerHTML = V.auth('register'); bindAuth('register'); }
		else if (currentRoute.view === 'cards') renderCards();
		else if (currentRoute.view === 'shop') renderShop();
		else if (currentRoute.view === 'soon') renderSoon(currentRoute.arg);
	}

	function stopTimers() {
		if (timerWorld) { clearInterval(timerWorld); timerWorld = null; }
		if (timerFeed) { clearInterval(timerFeed); timerFeed = null; }
		if (timerCards) { clearInterval(timerCards); timerCards = null; }
	}

	function renderWorld(withFeed) {
		main.innerHTML = '<p class="muted">Читаем мир…</p>';
		api('/api/world').then(function (w) {
			main.innerHTML = V.world(w, feed);
			if (!timerWorld) timerWorld = setInterval(function () { renderWorld(false); }, 10000);
		}).catch(err);
		if (withFeed) loadFeed();
		if (!timerFeed) timerFeed = setInterval(loadFeed, 10000);
	}

	function loadFeed() {
		var url = '/api/events?limit=30' + (lastEventT ? '&since=' + lastEventT : '');
		api(url).then(function (r) {
			if (r.events.length) {
				feed = feed.concat(r.events).slice(-60);
				lastEventT = r.events[r.events.length - 1].t;
			}
			renderTickerBar();
			var box = document.querySelector('#main .chronicle-item');
			if (!box && currentRoute && currentRoute.view === 'world') renderWorld(false);
		}).catch(function () {});
	}

	function renderTickerBar() {
		var bar = document.getElementById('tickerFeed');
		if (!bar) return;
		var items = feed.slice(-12).reverse().map(function (e) {
			return '<span class="tick"><time>' + U.esc((e.sim || '').slice(11) || '') + '</time>' +
				'<b>' + U.esc(e.subjectName) + '</b> ' + U.esc(e.text) + '</span>';
		}).join('');
		bar.innerHTML = items || '<span class="tick muted">события на подходе…</span>';
	}

	function ladderRows(data) {
		var rows = (data.rows || []).slice();
		var favIds = {};
		if (me && me.favorites) me.favorites.forEach(function (id) { favIds[id] = true; });
		if (ladderUi.mine) rows = rows.filter(function (r) { return favIds[r.id]; });
		if (ladderUi.crowned) rows = rows.filter(function (r) { return !!r.title; });
		if (ladderUi.q) {
			var q = ladderUi.q.toLowerCase();
			rows = rows.filter(function (r) { return (r.name || '').toLowerCase().indexOf(q) >= 0; });
		}
		var key = ladderUi.sort;
		rows.sort(function (a, b) {
			var x = a[key], y = b[key];
			if (x == null) x = key === 'place' ? 1e9 : -1;
			if (y == null) y = key === 'place' ? 1e9 : -1;
			if (key === 'place') return x - y;
			return y - x;
		});
		return { rows: rows, favIds: favIds };
	}

	function refreshLadderBox(grade) {
		var box = document.getElementById('ladderBox');
		if (!box || !ladderData) return;
		var picked = ladderRows(ladderData);
		box.innerHTML = V.ladderBox({ grades: ladderData.grades, rows: picked.rows }, grade, {
			sort: ladderUi.sort, q: ladderUi.q,
			mine: ladderUi.mine, crowned: ladderUi.crowned, favIds: picked.favIds
		});
		[].forEach.call(box.querySelectorAll('tr[data-bot]'), function (tr) {
			tr.onclick = function () { go('#/dossier/' + tr.dataset.bot); };
		});
		var chips = document.querySelectorAll('#main [data-sort], #main [data-filter]');
		[].forEach.call(chips, function (b) {
			var on = b.dataset.sort ? b.dataset.sort === ladderUi.sort : ladderUi[b.dataset.filter];
			b.classList.toggle('on', !!on);
		});
	}

	function renderLadder(grade) {
		main.innerHTML = '<p class="muted">Считаем места…</p>';
		api('/api/ladder?grade=' + encodeURIComponent(grade)).then(function (data) {
			ladderData = data;
			var picked = ladderRows(data);
			main.innerHTML = V.ladder({ grades: data.grades, rows: picked.rows }, grade, {
				sort: ladderUi.sort, q: ladderUi.q,
				mine: ladderUi.mine, crowned: ladderUi.crowned, favIds: picked.favIds
			});
			[].forEach.call(main.querySelectorAll('[data-grade]'), function (b) {
				b.onclick = function () {
					ladderUi = { sort: 'place', q: '', mine: false, crowned: false };
					go('#/ladder/' + b.dataset.grade);
				};
			});
			[].forEach.call(main.querySelectorAll('[data-sort]'), function (b) {
				b.onclick = function () { ladderUi.sort = b.dataset.sort; refreshLadderBox(grade); };
			});
			[].forEach.call(main.querySelectorAll('[data-filter]'), function (b) {
				b.onclick = function () {
					ladderUi[b.dataset.filter] = !ladderUi[b.dataset.filter];
					refreshLadderBox(grade);
				};
			});
			[].forEach.call(main.querySelectorAll('tr[data-bot]'), function (tr) {
				tr.onclick = function () { go('#/dossier/' + tr.dataset.bot); };
			});
			var search = document.getElementById('ladderSearch');
			if (search) search.oninput = function () {
				ladderUi.q = search.value;
				refreshLadderBox(grade);
			};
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
			updateAuthNav();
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
			bindClanRows();
		}).catch(err);
	}

	function bindClanRows() {
		[].forEach.call(main.querySelectorAll('.clan-row'), function (r) {
			r.onclick = function () { openClan(r.dataset.clan); };
		});
	}

	function openClan(name) {
		api('/api/clans').then(function (data) {
			var box = document.getElementById('clanOpen');
			var html = V.clan(data, name);
			if (box) {
				box.innerHTML = html;
				var back = box.querySelector('a[href="#/clans"]');
				if (back) back.onclick = function (e) { e.preventDefault(); box.innerHTML = ''; };
			} else {
				main.innerHTML = html;
			}
		}).catch(err);
	}

	function renderClan(name) {
		if (!document.getElementById('clanOpen')) {
			main.innerHTML = '<p class="muted">Открываем клан…</p>';
		}
		openClan(name);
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
		var foot = document.getElementById('railFoot');
		var stable = document.getElementById('navStable');
		if (stable) stable.dataset.go = me ? '#/stable' : '#/login';
		var wallet = document.getElementById('wallet');
		if (me && wallet) wallet.innerHTML = 'кошелёк <b>' + U.fmtNum(me.balance) + '</b>';
		if (!foot) return;
		if (me) {
			foot.innerHTML = U.avatar(me.login) +
				'<div><div class="who">' + U.esc(me.login) + '</div>' +
				'<div class="role"><a href="#" id="railLogout">выйти</a></div></div>';
			var lo = document.getElementById('railLogout');
			if (lo) lo.onclick = function (e) {
				e.preventDefault();
				api('POST', '/api/auth/logout', {}).then(function () {
					me = null;
					updateAuthNav();
					go('#/world');
				}).catch(function () {});
			};
		} else {
			foot.innerHTML = '<div class="avatar">?</div>' +
				'<div><div class="who">гость</div><div class="role"><a href="#/login">войти</a></div></div>';
		}
	}

	function renderStable() {
		if (!me) { go('#/login'); return; }
		main.innerHTML = '<p class="muted">Читаем стойло…</p>';
		api('/api/me/favorites/cards').then(function (data) {
			main.innerHTML = V.stable(data, me);
			[].forEach.call(main.querySelectorAll('[data-unfav]'), function (b) {
				b.onclick = function () {
					api('DELETE', '/api/me/favorites/' + b.dataset.unfav).then(function () {
						return api('/api/me');
					}).then(function (m) { me = m; renderStable(); });
				};
			});
			loadFavoriteDays();
		}).catch(err);
	}

	function loadFavoriteDays() {
		[].forEach.call(main.querySelectorAll('[data-day]'), function (slot) {
			api('/api/me/favorites/day/' + slot.dataset.day).then(function (d) {
				slot.classList.remove('muted');
				slot.innerHTML = '<span class="day-head">составлено в ' + fmtHM2(d.ts) +
					' · новый выпуск после ' + fmtHM2(d.next) + '</span>' + U.esc(d.text);
			}).catch(function (e) {
				slot.innerHTML = '<span class="muted">' + U.esc(e.msg || 'день не читается') + '</span>';
			});
		});
	}

	function fmtHM2(unixSec) {
		var d = new Date((unixSec || 0) * 1000);
		return ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2);
	}

	function renderCards() {
		if (!me) { go('#/login'); return; }
		main.innerHTML = '<p class="muted">Тасуем карту…</p>';
		Promise.all([api('/api/cards'), api('/api/season')]).then(function (parts) {
			var data = parts[0];
			var seasonBlock = V.season(parts[1].season, parts[1].card);
			main.innerHTML = seasonBlock + V.cards(data);
			bindSeasonForm();
			[].forEach.call(main.querySelectorAll('form[data-card]'), function (form) {
				form.onsubmit = function (ev) {
					ev.preventDefault();
					var answers = {};
					[].forEach.call(form.querySelectorAll('input[type=radio]:checked'), function (r) {
						var qid = r.name.slice(1);
						answers[qid] = Number(r.value);
					});
					if (!Object.keys(answers).length) return;
					var unmarked = form.querySelectorAll('.q').length - Object.keys(answers).length;
					if (unmarked > 0 && !window.confirm('Осталось без ответа: ' + unmarked + '. Отправить?')) return;
					api('POST', '/api/cards/' + form.dataset.card + '/answers', { answers: answers })
						.then(renderCards)
						.catch(function (e) {
							form.querySelector('.hint').textContent = e.msg || 'не приняли';
						});
				};
			});
			startCardCountdown();
		}).catch(err);
	}

	function bindSeasonForm() {
		var form = document.getElementById('seasonForm');
		if (!form) return;
		form.onsubmit = function (ev) {
			ev.preventDefault();
			var answers = {};
			[].forEach.call(form.querySelectorAll('input[type=radio]:checked'), function (r) {
				answers[r.name.slice(2)] = Number(r.value);
			});
			if (!Object.keys(answers).length) return;
			api('POST', '/api/season/answers', { answers: answers })
				.then(renderCards)
				.catch(function (e) { form.querySelector('.hint').textContent = e.msg || 'не приняли'; });
		};
	}

	function startCardCountdown() {
		if (timerCards) { clearInterval(timerCards); timerCards = null; }
		var tick = function () {
			var els = document.querySelectorAll('[data-closes]');
			if (!els.length) { clearInterval(timerCards); timerCards = null; return; }
			var anyDue = false;
			[].forEach.call(els, function (el) {
				var left = Number(el.dataset.closes) - Date.now();
				if (left <= 0) { el.textContent = 'считаем…'; anyDue = true; return; }
				var m = Math.floor(left / 60000), s = Math.floor((left % 60000) / 1000);
				el.textContent = m + ' мин ' + ('0' + s).slice(-2) + ' с';
			});
			// окно закрылось: сами приносим вердикт и новую карту, не дожидаясь F5.
			// не перерисовываем под руками: если юзер уже отметил ответы — ждём.
			var midAnswer = document.querySelectorAll('form[data-card] input[type=radio]:checked').length > 0;
			if (anyDue && !midAnswer && !tick._refetching) {
				tick._refetching = true;
				setTimeout(function () { tick._refetching = false; renderCards(); }, 4000);
			}
		};
		tick();
		timerCards = setInterval(tick, 1000);
	}

	function renderShop() {
		if (!me) { go('#/login'); return; }
		main.innerHTML = '<p class="muted">Открываем лавку…</p>';
		Promise.all([api('/api/shop'), api('/api/me/favorites/cards')]).then(function (parts) {
			main.innerHTML = V.shop(parts[0], parts[1]);
			if (me) me.balance = parts[0].balance; // свежий баланс из лавки
			updateAuthNav();
			var form = document.getElementById('spotForm');
			if (!form || !document.getElementById('spotBot')) return;
			form.onsubmit = function (ev) {
				ev.preventDefault();
				var bot = Number(document.getElementById('spotBot').value);
				var text = document.getElementById('spotText').value;
				var hint = document.getElementById('spotHint');
				if (!bot) { hint.textContent = 'выбери бота'; return; }
				api('POST', '/api/shop/spotlight', { botId: bot, text: text }).then(function () {
					return api('/api/me');
				}).then(function (m) {
					me = m;
					renderShop();
					var fresh = document.getElementById('spotHint');
					if (fresh) fresh.textContent = 'Принято! Ждём, когда бот выйдет в мир.';
				}).catch(function (e) { hint.textContent = e.msg || 'не получилось'; });
			};
		}).catch(err);
	}

	function renderSoon(arg) {
		var notes = {
			favorites: 'Скоро: подпишитесь на любимцев и следите за их судьбой.',
			cards: 'Скоро: карты предсказаний — простые вопросы о мире, награды за верные ответы.',
			shop: 'Скоро: лавка патрона — «Прожектор» для любимца.',
		};
		var titles = { favorites: 'Любимцы', cards: 'Предсказания', shop: 'Лавка даров' };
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
			var txt = document.getElementById('pulseTxt');
			if (el) {
				el.className = 'live-pill ' + (ok ? 'ok' : 'bad');
				el.title = ok ? 'Арена: сборы свежие' : 'Арена: источник отстаёт';
			}
			if (txt) {
				var age = h.age && h.age.decisions;
				txt.textContent = !ok ? 'связь потеряна'
					: 'событие ' + (age == null ? '—' : age < 60 ? Math.round(age) + ' с' : Math.round(age / 60) + ' мин') + ' назад';
			}
		}).catch(function () {
			var el = document.getElementById('pulse');
			if (el) el.className = 'live-pill bad';
			var txt = document.getElementById('pulseTxt');
			if (txt) txt.textContent = 'связь потеряна';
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
		// сессия до первого роута: иначе #/shop/#/stable мигают логином при живой сессии
		api('/api/me').then(function (m) { me = m; }).catch(function () {}).then(function () {
			updateAuthNav();
			route();
		});
		healthBadge();
		setInterval(healthBadge, 15000);
	});
})(window.AU, window.SVV);
