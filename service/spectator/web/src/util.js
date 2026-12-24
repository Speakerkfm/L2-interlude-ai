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
		parts.push(known ? itemRu(known) : item.itemId);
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

	/* Локализация предметов (SP-R5): словарь топовых токенов живых досье.
	   Существительное + род; прилагательное согласуется; родительный («of X»
	   и пред-позиция) идёт после существительного. Неизвестные слова — имена
	   собственные, остаются как есть. */
	var RU_NOUN = {
		earring: ['Серьга', 'f'], ring: ['Кольцо', 'n'], necklace: ['Ожерелье', 'n'],
		helmet: ['Шлем', 'm'], boots: ['Сапоги', 'p'], gauntlets: ['Рукавицы', 'p'],
		gaiters: ['Набедренники', 'p'], breastplate: ['Кираса', 'f'], tunic: ['Туника', 'f'],
		stockings: ['Чулки', 'p'], gloves: ['Перчатки', 'p'], shoes: ['Ботинки', 'p'],
		shirt: ['Рубашка', 'f'], mail: ['Кольчуга', 'f'], plate: ['Латы', 'p'],
		sword: ['Меч', 'm'], staff: ['Посох', 'm'], dagger: ['Кинжал', 'm'],
		bow: ['Лук', 'm'], shield: ['Щит', 'm'], potion: ['Зелье', 'n'],
		scroll: ['Свиток', 'm'], fragment: ['Осколок', 'm'], rod: ['Удочка', 'f'],
		bracer: ['Нарукавник', 'm'], key: ['Ключ', 'm'], arrow: ['Стрела', 'f'],
		pants: ['Штаны', 'p'], collar: ['Ошейник', 'm'], cap: ['Шапка', 'f'],
		food: ['Корм', 'm'], soulshot: ['Заряд Души', 'm'], leather: ['Кожа', 'f'],
		varnish: ['Лак', 'm'], coal: ['Уголь', 'm'], bone: ['Кость', 'f'],
		crystal: ['Кристалл', 'm'], hood: ['Капюшон', 'm'], dragonflute: ['Флейта', 'f'],
		spiritshot: ['Заряд Души', 'm'], ticket: ['Билет', 'm'], proof: ['Свидетельство', 'n'],
		spice: ['Приправа', 'f'], chime: ['Бубенец', 'm'], ocarina: ['Окарина', 'f'],
		circlet: ['Венец', 'm'], stem: ['Стебель', 'm'], ore: ['Руда', 'f'],
		rags: ['Лоскут', 'p'], rag: ['Лоскут', 'm'], thread: ['Нить', 'f'],
		hammer: ['Молот', 'm'], blade: ['Клинок', 'm'], scale: ['Чешуя', 'f'],
		oil: ['Масло', 'n'], panpipe: ['Свирель', 'f'], robe: ['Мантия', 'f'],
		charcoal: ['Уголь', 'm'], hemp: ['Волокно', 'm'], skin: ['Шкура', 'f']
	};
	var RU_ADJ = {
		bronze: 'Бронзов', mithril: 'Мифрилов', leather: 'Кожан', elven: 'Эльфийск',
		coral: 'Кораллов', blue: 'Син', banded: 'Наборн', enchanted: 'Зачарованн',
		inferno: 'Инфернов', fine: 'Отличн', steel: 'Стальн', silver: 'Серебрян',
		deluxe: 'Роскошн', plated: 'Пластинчат', cursed: 'Проклят', chain: 'Кольчат',
		blessed: 'Благословенн', iron: 'Железн', premium: 'Премиальн', shiny: 'Блестящ',
		braided: 'Плетён', berserker: 'Берсерк', shining: 'Сияющ'
	};
	var RU_END = { m: 'ый', f: 'ая', n: 'ое', p: 'ые' };
	var RU_OF = {
		strength: 'силы', anguish: 'муки', knowledge: 'знания', power: 'мощи',
		healing: 'лечения', escape: 'возврата', darkness: 'тьмы', dimension: 'измерения',
		dimensional: 'измерения', thief: 'вора', wolf: 'волка', wind: 'ветра',
		'c-grade': 'грейда C', 'b-grade': 'грейда B', 'd-grade': 'грейда D',
		'squire\'s': 'оруженосца', hatchling: 'дракончика', catching: 'ловли',
		fish: 'рыбы', race: 'гонок', monster: 'монстров', spirit: 'духа',
		'sage\'s': 'мудреца', seal: 'печати', animal: 'животного'
	};
	var RU_PHRASE = {
		'adena': 'Адена', 'lesser healing potion': 'Малое зелье лечения',
		'shadow item': 'Теневой предмет', 'soulshot': 'Заряд Души',
		'scroll of escape': 'Свиток возврата', 'dimensional fragment': 'Мерный осколок',
		'monster race ticket - single': 'Билет на гонку монстров',
		'food for hatchling': 'Корм для дракончика'
	};

	function itemRu(name) {
		if (!name) return name;
		var lower = String(name).toLowerCase();
		var phrase = RU_PHRASE[lower];
		if (phrase) return phrase;
		if (lower.indexOf('shadow item:') === 0)
		{
			return 'Теневой предмет: ' + itemRu(String(name).slice('Shadow Item:'.length));
		}
		var tokens = lower.replace(/[:]/g, ' ').split(/\s+/).filter(Boolean);
		var gens = [], adjs = [], noun = null;
		var hasPure = tokens.some(function (tk) {
			var t = tk.replace(/[^a-z'-]/g, '');
			return t && RU_NOUN[t] && !RU_ADJ[t];
		});
		for (var i = 0; i < tokens.length; i++) {
			var t = tokens[i].replace(/[^a-z'-]/g, '');
			if (!t) continue;
			if (t === 'of' || t === 'item' || t === 'grade' || t === 'for' || t === 'a') continue;
			// «leather» — и материал, и прилагательное: материал, если чистого существительного нет
			if (RU_NOUN[t] && (!RU_ADJ[t] || !hasPure)) { noun = RU_NOUN[t]; continue; }
			if (RU_OF[t]) { gens.push(RU_OF[t]); continue; }
			if (RU_ADJ[t]) { adjs.push(RU_ADJ[t]); continue; }
			gens.push(t); // неизвестное — как уточнение после (имя собственное)
		}
		if (!noun) return name; // без словарного существительного — как есть
		var out = adjs.map(function (stem) { return stem + RU_END[noun[1]]; });
		out.push(noun[0]);
		return out.concat(gens).join(' ');
	}

	/* Мечта движка — только по-русски (решение владельца 24-12): без сырого текста.
	   Четыре паттерна StatusDream покрывают всё множество; без паттерна — как есть. */
	function dreamRu(d) {
		if (!d) return null;
		var m;
		if ((m = d.match(/^Take its weapon to \+(\d+)$/))) return 'заточить своё оружие до +' + m[1];
		if ((m = d.match(/^Join a clan$/))) return 'вступупить в клан';
		if ((m = d.match(/^Raise its clan to level (\d+)$/))) return 'поднять свой клан до ' + m[1] + '-го уровня';
		if ((m = d.match(/^Out-level the rival at (\d+)$/))) return 'догнать своего соперника: прокачаться до ' + m[1] + '-го уровня';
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
		dreamRu: dreamRu, linkNames: linkNames, itemRu: itemRu
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = api;
	} else {
		root.AU = api;
	}
})(typeof window !== 'undefined' ? window : globalThis);
