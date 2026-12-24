/* Вьюхи «Арены»: чистые string-билдеры поверх данных API.
   Порядок конкатенации задаёт build.py: util → views → app. */
(function (root, U) {
	'use strict';

	function viewWorld(w, feed) {
		var boot = w.bootEvents || {};
		var top = (w.statusRace && w.statusRace.top) || [];
		var rows = top.slice(0, 10).map(function (t, i) {
			return '<li><b>' + (i + 1) + '</b> ' + U.botLink(t.id, t.name) +
				' <span class="muted">' + U.fmtScore(t.score) + '</span></li>';
		}).join('');
		var crowns = (w.crowns || []).map(function (c) {
			return '<div class="crown"><span class="badge crown">' + U.esc(c.title) + '</span> ' +
				U.botLink(c.id, c.name) + ' <span class="muted">' + U.esc(c.note || '') + '</span></div>';
		}).join('');
		var ticker = (feed || []).slice(-30).reverse().map(function (e) {
			return '<div class="tick"><time>' + U.esc((e.sim || '').slice(11) || '') + '</time>' +
				'<b>' + U.esc(e.subjectName) + '</b> ' + U.esc(e.text) + '</div>';
		}).join('');
		return '<section class="grid-hero">' +
			stat('PvP за 24ч', w.pvp24) + stat('PK за 24ч', w.pk24) +
			stat('Мечты сбываются/24ч', boot.dreams24) + stat('Куплено свитков/24ч', boot.scrolls24) +
			'</section>' +
			'<section class="cols"><div class="card"><h3>Топ статуса</h3><ol class="top">' + rows + '</ol></div>' +
			'<div class="card"><h3>Короны мира</h3>' + crowns + '</div></div>' +
			'<section class="card"><h3>Эфир мира</h3><div class="ticker">' + ticker + '</div></section>';
	}

	function stat(label, val) {
		return '<div class="stat"><b>' + U.esc(val == null ? '—' : val) + '</b><span>' + U.esc(label) + '</span></div>';
	}

	function viewLadder(data, grade) {
		var counts = data.grades || {};
		var tabs = ['S', 'A', 'B', 'C', 'D'].map(function (g) {
			return '<button class="chip' + (grade === g ? ' on' : '') + '" data-grade="' + g + '">' +
				g + ' <i>' + (counts[g] || 0) + '</i></button>';
		}).join('');
		var rows = (data.rows || []).map(function (r) {
			return '<tr data-bot="' + r.id + '">' +
				'<td class="num">' + (r.place || '') + '</td>' +
				'<td>' + U.gradeBadge(r.grade) + ' ' + U.esc(r.name) + U.crownBadge(r.title) +
				(r.hot ? ' <span class="badge hot">в бою</span>' : '') + '</td>' +
				'<td class="num">' + U.fmtScore(r.score) + '</td>' +
				'<td class="num ' + U.deltaCls(r.delta) + '">' + U.fmtDelta(r.delta) + '</td>' +
				'<td class="num">' + (r.level || '') + '</td>' +
				'<td class="num">' + U.fmtNum(r.adena) + '</td>' +
				'<td class="muted">' + U.esc(r.zone || '') + '</td></tr>';
		}).join('');
		return '<div class="tabs">' + tabs + '</div>' +
			'<table class="tbl"><thead><tr><th>#</th><th>Боец</th><th>Рейтинг</th><th>Динамика</th>' +
			'<th>Уровень</th><th>Богатство</th><th>Где сейчас</th></tr></thead>' +
			'<tbody>' + (rows || '<tr><td colspan="7" class="muted empty">В этом грейде пока никого</td></tr>') + '</tbody></table>';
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
		return '<header class="dossier-head"><h2>' + U.esc(d.name) + '</h2>' +
			U.gradeBadge(id.grade) + U.crownBadge(st.title) +
			' <span class="badge arch">' + U.esc(d.archetype || '') + '</span>' +
			V.favBtn(d, fav) + '</header>' +
			'<section class="cols">' +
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
			'<section class="cols">' +
			kvHtml('Лидер', U.botLink(c.leaderBot, c.leader)) +
			kv('Казна', U.fmtNum(c.treasury)) +
			kv('Взнос членов', (c.tithe || 0) + '% дохода') +
			kv('Размер', c.size + ' ботов') +
			kvHtml('Амбиции', 'до уровня ' + (c.ambition || '?')) +
			'</section>' +
			'<section class="cols"><div class="card"><h3>Цели</h3><ul class="top">' + (goals || '<li class="muted">—</li>') + '</ul></div>' +
			'<div class="card"><h3>Участники</h3><ul class="top">' + (members || '<li class="muted">—</li>') + '</ul></div></div>' +
			'<section class="card"><h3>Хроника клана</h3><div class="ticker">' + (log || '<span class="muted">Пока тихо.</span>') + '</div></section>' +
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
		return '<div class="clans">' + rows + '</div>';
	}

	function viewSoon(title, note) {
		return '<section class="card soon"><h3>' + U.esc(title) + '</h3><p class="muted">' +
			U.esc(note) + '</p></section>';
	}

	function viewStable(data, me) {
		var cards = (data.cards || []).map(function (c) {
			if (c.left) {
				return '<div class="fav-card left"><b>Бот #' + c.id + '</b>' +
					'<span class="muted">покинул мир</span>' +
					'<button class="mini" data-unfav="' + c.id + '">убрать</button></div>';
			}
			return '<div class="fav-card">' +
				'<div><b>' + U.botLink(c.id, c.name) + '</b> ' + U.gradeBadge(c.grade) + U.crownBadge(c.title) + '</div>' +
				'<div class="muted">ур. ' + (c.level || '?') + ' · место ' + (c.rank != null ? '#' + c.rank : '—') +
				' ' + U.fmtDelta(c.delta) + '</div>' +
				'<div class="fav-dream">' + U.esc(c.dream || '') + '</div>' +
				'<div class="fav-day" data-day="' + c.id + '"><span class="muted">День любимца ещё не написан…</span></div>' +
				'<button class="mini" data-unfav="' + c.id + '">убрать из стойла</button></div>';
		}).join('');
		var head = me ? '<div class="stable-me"><span>' + U.esc(me.login) + '</span>' +
			'<span class="badge amber">' + U.fmtNum(me.balance) + '</span></div>' : '';
		return head +
			'<section class="stable">' + (cards || '<p class="muted">Стойло пусто. Откройте досье бота и добавьте его в любимцы.</p>') + '</section>';
	}

	function viewAuth(mode, error) {
		var isReg = mode === 'register';
		return '<section class="card auth">' +
			'<h3>' + (isReg ? 'Регистрация' : 'Вход') + '</h3>' +
			(error ? '<p class="err">' + U.esc(error) + '</p>' : '') +
			'<label>Логин<input id="authLogin" maxlength="24" placeholder="3-24, латиница"></label>' +
			'<label>Пароль<input id="authPass" type="password" maxlength="64" placeholder="минимум 4 символа"></label>' +
			'<button id="authGo" class="primary">' + (isReg ? 'Зарегистрироваться' : 'Войти') + '</button>' +
			'<p class="muted">' + (isReg ? 'Уже есть аккаунт? ' : 'Впервые здесь? ') +
			'<a href="#/' + (isReg ? 'login' : 'register') + '">' + (isReg ? 'Войти' : 'Создать') + '</a></p>' +
			'</section>';
	}

	function dossierFavBtn(d, isFav) {
		if (isFav === undefined || isFav === null) return ''; // не залогинен
		return isFav ? '<button class="mini" id="favToggle" data-on="1">в стойле — убрать</button>'
			: '<button class="mini" id="favToggle">в стойло</button>';
	}

	var V = {
		world: viewWorld, ladder: viewLadder, dossier: viewDossier,
		clans: viewClans, clan: viewClan, soon: viewSoon, stat: stat, kv: kv,
		stable: viewStable, auth: viewAuth, favBtn: dossierFavBtn,
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = V;
	} else {
		root.SVV = V;
	}
})(typeof window !== 'undefined' ? window : globalThis,
	typeof window !== 'undefined' ? (window.AU || {}) : require('./util.js'));
