/* Вьюхи «Арены»: чистые string-билдеры поверх данных API.
   Порядок конкатенации задаёт build.py: util → views → app. */
(function (root, U) {
	'use strict';

	function viewWorld(w, feed) {
		var boot = w.bootEvents || {};
		var top = (w.statusRace && w.statusRace.top) || [];
		var rows = top.slice(0, 10).map(function (t, i) {
			return '<li><b>' + (i + 1) + '</b> ' + U.esc(t.name) +
				' <span class="muted">' + U.fmtScore(t.score) + '</span></li>';
		}).join('');
		var crowns = (w.crowns || []).map(function (c) {
			return '<div class="crown"><span class="badge crown">' + U.esc(c.title) + '</span> ' +
				U.esc(c.name) + ' <span class="muted">' + U.esc(c.note || '') + '</span></div>';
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

	function viewDossier(d) {
		var id = d.identity || {}, st = d.status || {}, tr = d.traits || {};
		var paperdoll = (d.gear && d.gear.paperdoll) || [];
		var inv = d.inventory || [];
		var slots = paperdoll.map(U.slotHtml).join('') || '<span class="muted">Пусто</span>';
		var bag = inv.map(U.slotHtml).join('') || '<span class="muted">Пусто</span>';
		var traits = ['ambition', 'sociability', 'loyalty', 'aggression', 'greed']
			.map(function (k) { return U.traitBar(k, tr[k]); }).join('');
		var clan = d.clan ? U.esc(d.clan.name) + ' <span class="muted">ур. ' + d.clan.level +
			' · казна ' + U.fmtNum(d.clan.treasury) + '</span>' : '—';
		return '<header class="dossier-head"><h2>' + U.esc(d.name) + '</h2>' +
			U.gradeBadge(id.grade) + U.crownBadge(st.title) +
			' <span class="badge arch">' + U.esc(d.archetype || '') + '</span></header>' +
			'<section class="cols">' +
			kv('Уровень', id.level + ' · ' + (id.activity || '')) +
			kv('Место в мире', st.rank != null ? '#' + st.rank + ' ' + U.fmtDelta(st.delta) : '—') +
			kv('Рейтинг', U.fmtScore(st.score)) +
			kv('Мечта', d.dream) +
			kv('Клан', clan) +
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

	function viewClans(data) {
		var rows = (data.rows || []).map(function (c) {
			var goals = (c.goals || []).map(function (g) { return U.esc(g.text); }).slice(0, 2).join(' · ');
			return '<div class="clan-row">' +
				'<div><b>' + U.esc(c.name) + '</b> <span class="muted">ур. ' + c.level + '</span></div>' +
				'<div class="muted">Лидер ' + U.esc(c.leader) + ' · ' + c.size + ' ботов · взнос ' +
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

	var V = {
		world: viewWorld, ladder: viewLadder, dossier: viewDossier,
		clans: viewClans, soon: viewSoon, stat: stat, kv: kv,
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = V;
	} else {
		root.SVV = V;
	}
})(typeof window !== 'undefined' ? window : globalThis,
	typeof window !== 'undefined' ? (window.AU || {}) : require('./util.js'));
