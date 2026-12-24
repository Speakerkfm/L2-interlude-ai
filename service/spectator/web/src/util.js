/* Чистые хелперы UI: работают и в браузере (глобал), и под node (тесты). */
(function (root) {
	'use strict';

	function esc(s) {
		return String(s == null ? '' : s)
			.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
			.replace(/"/g, '&quot;').replace(/'/g, '&#39;');
	}

	function fmtNum(n) {
		if (n == null) return '—';
		if (n >= 1000000) return (n / 1000000).toFixed(n % 1000000 === 0 ? 0 : 1) + ' млн';
		if (n >= 1000) return (n / 1000).toFixed(n % 1000 === 0 ? 0 : 1) + ' тыс';
		return String(n);
	}

	function fmtScore(s) {
		return s == null ? '—' : Number(s).toFixed(2);
	}

	function fmtDelta(d) {
		if (d == null || d === 0) return '';
		return (d > 0 ? '↑' : '↓') + Math.abs(d);
	}

	function deltaCls(d) {
		return d > 0 ? 'up' : d < 0 ? 'down' : '';
	}

	var GRADE_CLS = { S: 'g-s', A: 'g-a', B: 'g-b', C: 'g-c', D: 'g-d' };

	function gradeBadge(g) {
		if (!g) return '<span class="grade-badge grade-none">—</span>';
		return '<span class="grade-badge ' + (GRADE_CLS[g] || 'g-c') + '">' + esc(g) + '</span>';
	}

	var RU_TITLES = { Champion: 'Чемпион', Veteran: 'Ветеран', Tycoon: 'Богач', Dreadful: 'Гроза' };
	var RU_ARCH = { DUELIST: 'дуэлянт', TYCOON: 'магнат', WARLORD: 'завоеватель' };

	function titleRu(t) { return RU_TITLES[t] || t; }
	function archRu(a) { return RU_ARCH[a] || a; }

	function crownBadge(title) {
		if (!title) return '';
		return ' <span class="badge crown">★ ' + esc(titleRu(title)) + '</span>';
	}

	var ITEMS = null; // {id: [имя, индекс на листе]} — грузится из /assets/items.json
	var ICON = { size: 48, cols: 64 }; // тайл = рамка слота: без полей, без соседних ячеек

	function setItems(map) { ITEMS = map; }

	function slotHtml(item) {
		if (!item) return '<span class="slot empty"></span>';
		var meta = ITEMS && ITEMS[String(item.itemId)];
		var name = meta ? meta[0] : '';
		var idx = meta ? meta[1] : -1;
		var pos = idx >= 0 ? ' style="background-position:' + -(idx % ICON.cols) * ICON.size + 'px ' +
			'-' + Math.floor(idx / ICON.cols) * ICON.size + 'px;background-size:' +
			ICON.cols * ICON.size + 'px auto"' : '';
		var label = idx >= 0 ? name : itemIdShort(item);
		return '<span class="slot' + (idx >= 0 ? ' icon' : ' empty') + '"' + pos +
			' title="' + esc(itemName(item, name)) + '">' +
			(item.enchant > 0 ? '<i class="ench">+' + item.enchant + '</i>' : '') +
			'<em>' + esc(label) + '</em></span>';
	}

	function itemName(item, known) {
		var parts = [];
		if (item.enchant > 0) parts.push('+' + item.enchant);
		parts.push(known || item.itemId);
		if ((item.count || 1) > 1) parts.push('×' + item.count);
		parts.push(item.loc === 'PAPERDOLL' ? 'надето' : 'в сумке');
		return parts.join(' ');
	}

	function itemIdShort(item) {
		var id = String(item.itemId || '');
		return id.length > 4 ? id.slice(-4) : id;
	}

	function botLink(id, name) {
		if (!id || !name) return esc(name || '—');
		return '<a class="bot-link" href="#/dossier/' + id + '">' + esc(name) + '</a>';
	}

	function traitBar(name, val) {
		var v = Math.max(0, Math.min(100, val || 0));
		return '<div class="trait"><span>' + esc(name) + '</span>' +
			'<span class="bar"><i style="width:' + v + '%"></i></span>' +
			'<b>' + v + '</b></div>';
	}

	function avatar(name, lg) {
		var ini = (name || '?').trim().slice(0, 2).toUpperCase() || '?';
		return '<div class="avatar' + (lg ? ' lg' : '') + '">' + esc(ini) + '</div>';
	}

	var api = {
		esc: esc, fmtNum: fmtNum, fmtScore: fmtScore, fmtDelta: fmtDelta,
		deltaCls: deltaCls, gradeBadge: gradeBadge, crownBadge: crownBadge,
		slotHtml: slotHtml, traitBar: traitBar, setItems: setItems, botLink: botLink,
		avatar: avatar, titleRu: titleRu, archRu: archRu
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = api;
	} else {
		root.AU = api;
	}
})(typeof window !== 'undefined' ? window : globalThis);
