/* Вьюхи «Арены»: чистые string-билдеры поверх данных API.
   Порядок конкатенации задаёт build.py: util → views → app.
   Каркас и классы — эталон docs/spectator-visual.html (T-20.5). */
(function (root, U) {
	'use strict';

	function viewWorld(w, feed) {
		var boot = w.bootEvents || {};
		var top = (w.statusRace && w.statusRace.top) || [];
		var topRows = top.slice(0, 8).map(function (t, i) {
			return '<div class="row"><span class="n">' + (i + 1) + '</span>' +
				'<span class="name">' + U.botLink(t.id, t.name) + '</span>' +
				'<span class="sc">' + U.fmtScore(t.score) + '</span></div>';
		}).join('');
		var crowns = (w.crowns || []).map(function (c) {
			return '<div class="crown-line">' + U.crownBadge(c.title) +
				U.botLink(c.id, c.name) + ' <span class="muted">' + U.esc(c.note || '') + '</span></div>';
		}).join('') || '<p class="muted">Пока никто.</p>';
		var chronicle = (feed || []).slice(-30).reverse().map(function (e) {
			return '<div class="chronicle-item"><span class="t">' + U.esc((e.sim || '').slice(11) || '') + '</span>' +
				'<span><b>' + U.esc(e.subjectName) + '</b> ' + U.esc(e.text) + '</span></div>';
		}).join('') || '<p class="muted">Пока тихо.</p>';
		return '<section class="stat-grid">' +
			stat('PvP за 24ч', w.pvp24, 'pvp24') + stat('PK за 24ч', w.pk24, 'pk24') +
			stat('Мечты сбываются/24ч', boot.dreams24, 'dreams24') + stat('Куплено свитков/24ч', boot.scrolls24, 'scrolls24') +
			'</section>' +
			'<section class="world-grid">' +
			'<div class="card col"><h3>Хроника мира</h3>' + chronicle + '</div>' +
			'<div class="col">' +
			'<div class="card"><h3>Лестница · топ-8</h3><div class="mini-ladder">' + (topRows || '<p class="muted">Пока никто.</p>') + '</div></div>' +
			'<div class="card"><h3>Короны мира</h3>' + crowns + '</div>' +
			'</div></section>';
	}

	function stat(label, val, key) {
		return '<div class="stat" data-stat="' + U.esc(key) + '"><b>' + U.esc(val == null ? '—' : val) +
			'</b><span>' + U.esc(label) + '</span></div>';
	}

	function viewLadder(data, grade, ui) {
		ui = ui || {};
		var counts = data.grades || {};
		var tabs = ['S', 'A', 'B', 'C', 'D'].map(function (g) {
			return '<button class="chip' + (grade === g ? ' on' : '') + '" data-grade="' + g + '">' +
				g + ' <i>' + (counts[g] || 0) + '</i></button>';
		}).join('');
		var sorts = [
			['place', 'место'], ['score', 'рейтинг'], ['level', 'уровень'],
			['adena', 'богатство'], ['delta', 'рост за сутки']
		].map(function (s) {
			return '<button class="chip' + (ui.sort === s[0] ? ' on' : '') + '" data-sort="' + s[0] + '">' + s[1] + '</button>';
		}).join('');
		return '<div class="grade-tabs">' + tabs + '</div>' +
			'<p class="grade-note">Грейд — весовая категория по уровню: бот 45-го дерётся за первое место в грейде C, даже если в мире он четырёхсотый.</p>' +
			'<div class="toolbar">' +
			'<span class="kicker">сортировка:</span>' + sorts +
			'<div class="grow"></div>' +
			'<input class="search" id="ladderSearch" placeholder="поиск по имени…" value="' + U.esc(ui.q || '') + '">' +
			'<button class="chip' + (ui.mine ? ' on' : '') + '" data-filter="mine">твои</button>' +
			'<button class="chip' + (ui.crowned ? ' on' : '') + '" data-filter="crowned">коронованные</button>' +
			'</div>' +
			'<div id="ladderBox">' + ladderBox(data, grade, ui) + '</div>';
	}

	function ladderBox(data, grade, ui) {
		ui = ui || {};
		var counts = data.grades || {};
		var rows = (data.rows || []).map(function (r) {
			return '<tr data-bot="' + r.id + '" class="' + (ui.favIds && ui.favIds[r.id] ? 'mine' : '') + '">' +
				'<td class="num">' + (r.place || '') + '</td>' +
				'<td>' + U.gradeBadge(r.grade) + ' ' + U.esc(r.name) + U.crownBadge(r.title) +
				(r.hot ? ' <span class="badge hot">в бою</span>' : '') + '</td>' +
				'<td class="num">' + U.fmtScore(r.score) + '</td>' +
				'<td class="num ' + U.deltaCls(r.delta) + '">' + U.fmtDelta(r.delta) + '</td>' +
				'<td class="num">' + (r.level || '') + '</td>' +
				'<td class="num">' + U.fmtNum(r.adena) + '</td>' +
				'<td class="muted">' + U.esc(r.zone || '') + '</td></tr>';
		}).join('');
		var shown = (data.rows || []).length;
		var total = counts[grade] || shown;
		return '<table class="ladder"><thead><tr><th style="width:64px">#</th><th>Имя</th><th class="num">Рейтинг</th>' +
			'<th class="num">Рост</th><th class="num">Уровень</th><th class="num">Богатство</th><th>Где сейчас</th></tr></thead>' +
			'<tbody>' + (rows || '<tr><td colspan="7" class="muted empty">В этом грейде пока никого</td></tr>') + '</tbody></table>' +
			'<div class="ladder-foot"><div>показано ' + shown + ' из ' + total + '</div><div class="grow"></div>' +
			'<em>нажмите на строку — откроется личное дело</em></div>';
	}

	function viewDossier(d, fav) {
		var id = d.identity || {}, st = d.status || {}, tr = d.traits || {};
		var paperdoll = (d.gear && d.gear.paperdoll) || [];
		var inv = d.inventory || [];
		var slots = paperdoll.map(U.slotHtml).join('') || '<span class="muted">Пусто</span>';
		var bag = inv.map(U.slotHtml).join('') || '<span class="muted">Пусто</span>';
		var traits = ['ambition', 'sociability', 'loyalty', 'aggression', 'greed']
			.map(function (k) { return U.traitBar(k, tr[k]); }).join('');
		var clan = d.clan ? '<a class="clan-link" href="#/clan/' + encodeURIComponent(d.clan.name) + '">' +
			U.esc(d.clan.name) + '</a> <span class="muted">ур. ' + d.clan.level +
			' · казна ' + U.fmtNum(d.clan.treasury) + '</span>' : '—';
		return '<header class="dossier-head">' + U.avatar(d.name, true) + '<h2>' + U.esc(d.name) + '</h2>' +
			U.gradeBadge(id.grade) + U.crownBadge(st.title) +
			' <span class="badge arch">' + U.esc(U.archRu(d.archetype || '') || '') + '</span>' +
			V.favBtn(d, fav) + '</header>' +
			'<section class="kv-grid">' +
			kv('Уровень', id.level + ' · ' + (id.activity || '')) +
			kv('Место в мире', st.rank != null ? '#' + st.rank + ' ' + U.fmtDelta(st.delta) : '—') +
			kv('Рейтинг', U.fmtScore(st.score)) +
			kv('Мечта', d.dream) +
			kvHtml('Клан', clan) +
			kv('PvP / PK', (d.combat.pvpKills || 0) + ' / ' + (d.combat.pkKills || 0)) +
			kv('На счету', U.fmtNum((d.economy || {}).adena)) +
			kv('Соперники впереди', st.ahead != null ? st.ahead : '—') +
			'</section>' +
			'<section class="cols"><div class="card"><h3>Характер</h3>' + traits + '</div>' +
			'<div class="card"><h3>Снаряжение</h3><div class="slots">' + slots + '</div></div>' +
			'<div class="card"><h3>Сумка</h3><div class="slots">' + bag + '</div></div></section>';
	}

	function kv(k, v) {
		return '<div class="kv"><span>' + U.esc(k) + '</span><b>' + (v == null ? '—' : U.esc(v)) + '</b></div>';
	}
	function viewClan(data, name) {
		var c = (data.rows || []).filter(function (x) { return x.name === name; })[0];
		if (!c) return '<section class="card"><h3>' + U.esc(name) + '</h3><p class="muted">Клан не найден.</p></section>';
		var members = (c.members || []).map(function (m) {
			return '<li>' + U.botLink(m.bot, m.name) +
				' <span class="muted">ур. ' + (m.level || '?') + (m.role && m.role !== 'member' ? ' · ' + U.esc(roleRu(m.role)) : '') +
				(m.mood != null ? ' · ' + U.esc(m.moodWhy || '') : '') + '</li>';
		}).join('');
		var goals = (c.goals || []).map(function (g) { return '<li>' + U.esc(g.text) +
			(g.waits ? ' <span class="muted">' + U.esc(g.waits) + '</span>' : '') + '</li>'; }).join('');
		var log = (c.log || []).slice(-8).reverse().map(function (l) {
			return '<div class="tick">' + U.esc(l.text) + '</div>';
		}).join('');
		return '<header class="dossier-head"><h2>' + U.esc(c.name) + '</h2>' +
			'<span class="badge amber">ур. ' + c.level + '</span></header>' +
			'<section class="kv-grid">' +
			kvHtml('Лидер', U.botLink(c.leaderBot, c.leader)) +
			kv('Казна', U.fmtNum(c.treasury)) +
			kv('Взнос членов', (c.tithe || 0) + '% дохода') +
			kv('Размер', c.size + ' ботов') +
			kvHtml('Амбиции', 'до уровня ' + (c.ambition || '?')) +
			'</section>' +
			'<section class="cols"><div class="card"><h3>Цели</h3><ul class="top">' + (goals || '<li class="muted">—</li>') + '</ul></div>' +
			'<div class="card"><h3>Участники</h3><ul class="top">' + (members || '<li class="muted">—</li>') + '</ul></div></section>' +
			'<section class="card"><h3>Хроника клана</h3>' + (log || '<span class="muted">Пока тихо.</span>') + '</section>' +
			'<p><a href="#/clans">← Все кланы</a></p>';
	}

	function roleRu(r) {
		return { leader: 'лидер', officer: 'офицер' }[r] || r;
	}

	function kvHtml(k, html) {
		return '<div class="kv"><span>' + U.esc(k) + '</span><b>' + html + '</b></div>';
	}

	function viewClans(data) {
		var rows = (data.rows || []).map(function (c) {
			var goals = (c.goals || []).map(function (g) { return U.esc(g.text); }).slice(0, 2).join(' · ');
			return '<div class="clan-row" data-clan="' + U.esc(c.name) + '">' +
				'<div><b>' + U.esc(c.name) + '</b> <span class="muted">ур. ' + c.level + '</span></div>' +
				'<div class="muted">Лидер ' + U.botLink(c.leaderBot, c.leader) + ' · ' + c.size + ' ботов · взнос ' +
				(c.tithe || 0) + '%</div>' +
				'<div><span class="badge amber">Казна ' + U.fmtNum(c.treasury) + '</span>' +
				(goals ? ' <span class="muted">' + goals + '</span>' : '') + '</div></div>';
		}).join('');
		return '<div class="clans-split"><div>' + rows + '</div><div id="clanOpen"></div></div>';
	}

	function viewSoon(title, note) {
		return '<section class="card soon"><h3>' + U.esc(title) + '</h3><p class="muted">' +
			U.esc(note) + '</p></section>';
	}

	function viewStable(data, me) {
		var cards = (data.cards || []).map(function (c) {
			if (c.left) {
				return '<div class="fav-card left"><div class="fav-head"><b>Бот #' + c.id + '</b></div>' +
					'<span class="muted">покинул мир</span>' +
					'<div class="fav-foot"><button class="mini" data-unfav="' + c.id + '">убрать</button></div></div>';
			}
			return '<div class="fav-card">' +
				'<div class="fav-head">' + U.avatar(c.name, true) +
				'<span class="name">' + U.botLink(c.id, c.name) + '</span>' +
				'<span class="rank">#' + (c.rank != null ? c.rank : '—') + '</span></div>' +
				'<div>' + U.gradeBadge(c.grade) + U.crownBadge(c.title) + ' <span class="muted">ур. ' + (c.level || '?') + '</span></div>' +
				(c.dream ? '<div class="fav-dream">Мечта: ' + U.esc(c.dream) + '</div>' : '') +
				'<div class="fav-day muted" data-day="' + c.id + '">Собираем события…</div>' +
				'<div class="fav-foot"><a class="btn" href="#/dossier/' + c.id + '">личное дело</a>' +
				'<button class="mini" data-unfav="' + c.id + '">убрать из стойла</button></div></div>';
		}).join('') || '<section class="card soon"><p class="muted">Стойло пусто. Открой личное дело бота и нажми «в стойло».</p></section>';
		var head = me ? '<div class="stable-me">' + U.avatar(me.login) + '<b>' + U.esc(me.login) + '</b>' +
			'<span class="muted">кошелёк ' + U.fmtNum(me.balance) + ' монет</span></div>' : '';
		return head + '<section class="stable-grid">' + cards + '</section>';
	}

	function viewAuth(mode, error) {
		var reg = mode === 'register';
		return '<section class="card auth"><h3>' + (reg ? 'Регистрация' : 'Вход') + '</h3>' +
			(error ? '<p class="err">' + U.esc(error) + '</p>' : '') +
			'<label>Логин<input id="authLogin" autocomplete="username"></label>' +
			'<label>Пароль<input id="authPass" type="password" autocomplete="current-password"></label>' +
			'<button id="authGo">' + (reg ? 'Зарегистрироваться' : 'Войти') + '</button>' +
			'<p class="hint"><a href="#/' + (reg ? 'login' : 'register') + '">' +
			(reg ? 'уже есть аккаунт — войти' : 'нет аккаунта — зарегистрироваться') + '</a></p></section>';
	}

	function dossierFavBtn(d, isFav) {
		if (isFav === undefined || isFav === null) return '';
		return isFav
			? '<button class="mini" id="favToggle" data-on="1">убрать из стойла</button>'
			: '<button class="btn btn-primary" id="favToggle" data-on="0">в стойло</button>';
	}

	var V = {
		world: viewWorld,
		ladder: viewLadder,
		ladderBox: ladderBox,
		dossier: viewDossier,
		clans: viewClans,
		clan: viewClan,
		stable: viewStable,
		auth: viewAuth,
		soon: viewSoon,
		favBtn: dossierFavBtn
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = V;
	} else {
		root.SVV = V;
	}
})(typeof window !== 'undefined' ? window : globalThis,
	typeof window !== 'undefined' ? (window.AU || {}) : require('./util.js'));
