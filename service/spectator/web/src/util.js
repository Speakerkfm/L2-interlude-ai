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
		return String(Math.round(Number(n) || 0)).replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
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

	function gradeBadge(g) {
		if (!g) return '<span class="gletter grade-none">—</span>';
		return '<span class="gletter ' + esc(g) + '">' + esc(g) + '</span>';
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

	/* Расшифровка мечты: движковый текст — русский смысл. Мечта без паттерна остаётся как есть. */
	function dreamRu(d) {
		if (!d) return null;
		var m;
		if ((m = d.match(/^Take its weapon to \+(\d+)$/))) return d + ' — заточить своё оружие до +' + m[1];
		if ((m = d.match(/^Join a clan$/))) return d + ' — вступить в клан';
		if ((m = d.match(/^Raise its clan to level (\d+)$/))) return d + ' — поднять свой клан до ' + m[1] + '-го уровня';
		if ((m = d.match(/^Out-level the rival at (\d+)$/))) return d + ' — догнать своего соперника: прокачаться до ' + m[1] + '-го уровня';
		return d;
	}

	/* Оборачивает известные имена ботов в ссылки на досье. text уже экранирован. */
	function linkNames(text, nameIndex) {
		var out = String(text == null ? '' : text);
		if (!nameIndex) return out;
		Object.keys(nameIndex).forEach(function (name) {
			var e = esc(name);
			if (e && out.indexOf(e) >= 0) {
				out = out.split(e).join('<a class="bot-link" href="#/dossier/' + nameIndex[name] + '">' + e + '</a>');
			}
		});
		return out;
	}

	function traitBar(name, val) {
		var v = Math.max(0, Math.min(100, val || 0));
		return '<div class="trait"><span class="k">' + esc(name) + '</span>' +
			'<span class="bar"><i style="width:' + v + '%"></i></span>' +
			'<span class="v">' + v + '</span></div>';
	}

	function avatar(name, lg) {
		var ini = (name || '?').trim().slice(0, 2).toUpperCase() || '?';
		return '<div class="avatar' + (lg ? ' lg' : '') + '">' + esc(ini) + '</div>';
	}

	var api = {
		esc: esc, fmtNum: fmtNum, fmtScore: fmtScore, fmtDelta: fmtDelta,
		deltaCls: deltaCls, gradeBadge: gradeBadge, crownBadge: crownBadge,
		slotHtml: slotHtml, traitBar: traitBar, setItems: setItems, botLink: botLink,
		avatar: avatar, titleRu: titleRu, archRu: archRu,
		dreamRu: dreamRu, linkNames: linkNames
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = api;
	} else {
		root.AU = api;
	}
})(typeof window !== 'undefined' ? window : globalThis);
