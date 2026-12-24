/* Вьюхи «Арены»: чистые string-билдеры поверх данных API.
   Порядок конкатенации задаёт build.py: util → views → app.
   Разметка — эталон docs/spectator-visual.html (T-20.5 R2). */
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
		var day = [
			['PvP за 24ч', w.pvp24],
			['PK за 24ч', w.pk24],
			['мечты исполнилось', boot.dreams24],
			['свитки куплены', boot.scrolls24]
		].map(function (r) {
			return '<div class="chronicle-item"><span class="t">◆</span><span>' + r[0] +
				': <b>' + U.esc(r[1] == null ? '—' : r[1]) + '</b></span></div>';
		}).join('');
		return '<section class="world-grid">' +
			'<div>' +
			'<div class="card"><h3>Хроника мира</h3>' + chronicle + '</div>' +
			'</div><div>' +
			'<div class="card"><h3>Лестница · топ-8</h3><div class="mini-ladder">' + (topRows || '<p class="muted">Пока никто.</p>') + '</div></div>' +
			'<div class="card"><h3>Короны мира</h3>' + crowns + '</div>' +
			'<div class="card"><h3>Мир за сутки</h3>' + day + '</div>' +
			'</div></section>';
	}

	function viewLadder(data, grade, ui) {
		ui = ui || {};
		var counts = data.grades || {};
		var total = Object.keys(counts).reduce(function (acc, k) { return acc + (counts[k] || 0); }, 0);
		var tabs = ['<button class="chip' + (grade === 'all' ? ' on' : '') + '" data-grade="all">' +
			'Общий <i>' + total + '</i></button>'].concat(
			['S', 'A', 'B', 'C', 'D'].map(function (g) {
				return '<button class="chip' + (grade === g ? ' on' : '') + '" data-grade="' + g + '">' +
					g + ' <i>' + (counts[g] || 0) + '</i></button>';
			})).join('');
		var sorts = [
			['place', 'место'], ['score', 'рейтинг'], ['level', 'уровень'],
			['adena', 'богатство'], ['delta', 'рост за сутки']
		].map(function (s) {
			return '<button class="chip' + (ui.sort === s[0] ? ' on' : '') + '" data-sort="' + s[0] + '">' + s[1] + '</button>';
		}).join('');
		return '<div class="grade-tabs">' + tabs + '</div>' +
			'<p class="grade-note">Грейд — весовая категория по уровню: бот 45-го дерётся за первое место в грейде C, даже если в мире он четырёхсотый. «Общий» — вся лестница сразу.</p>' +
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
				'<td><span class="who">' + U.gradeBadge(r.grade) + ' ' + U.esc(r.name) +
				(r.hot ? ' <span class="wr">в бою</span>' : '') + U.crownBadge(r.title) + '</span></td>' +
				'<td class="num">' + U.fmtScore(r.score) + '</td>' +
				'<td class="num ' + U.deltaCls(r.delta) + '">' + U.fmtDelta(r.delta) + '</td>' +
				'<td class="num">' + (r.level || '') + '</td>' +
				'<td class="num">' + U.fmtNum(r.adena) + '</td>' +
				'<td class="muted">' + U.esc(r.zone || '') + '</td></tr>';
		}).join('');
		var shown = (data.rows || []).length;
		var total = grade === 'all'
			? Object.keys(counts).reduce(function (acc, k) { return acc + (counts[k] || 0); }, 0)
			: (counts[grade] || shown);
		return '<table class="ladder"><thead><tr><th style="width:64px">#</th><th>Имя</th><th class="num">Рейтинг</th>' +
			'<th class="num">Рост</th><th class="num">Уровень</th><th class="num">Богатство</th><th>Где сейчас</th></tr></thead>' +
			'<tbody>' + (rows || '<tr><td colspan="7" class="muted" style="text-align:center;padding:24px">В этом грейде пока никого</td></tr>') + '</tbody></table>' +
			'<div class="ladder-foot"><div>показано ' + shown + ' из ' + total + '</div><div class="grow"></div>' +
			'<em>нажмите на строку — откроется личное дело</em></div>';
	}

	function viewDossier(d, fav) {
		var id = d.identity || {}, st = d.status || {}, tr = d.traits || {};
		var paperdoll = (d.gear && d.gear.paperdoll) || [];
		var inv = d.inventory || [];
		var slots = paperdoll.map(U.slotHtml).join('') || '<span class="muted">Пусто.</span>';
		var bag = inv.map(U.slotHtml).join('') || '<span class="muted">Пусто.</span>';
		var traits = [
			['амбициозность', tr.ambition], ['общительность', tr.sociability],
			['верность клану', tr.loyalty], ['агрессия', tr.aggression], ['жадность', tr.greed]
		].map(function (t) { return U.traitBar(t[0], t[1]); }).join('');
		var own = (d.events || []).slice(0, 12).map(function (e) {
			return '<div class="dec"' + (e.drama ? ' data-drama="' + e.drama + '"' : '') + '>' +
				'<span class="t">' + U.esc((e.sim || '').slice(11) || '') + '</span>' +
				'<span>' + U.esc(e.text) + '</span></div>';
		}).join('') || '<p class="muted">Пока тихо — события появятся, как только бот что-нибудь сделает.</p>';
		var clan = d.clan
			? '<a class="clan-link" href="#/clan/' + encodeURIComponent(d.clan.name) + '">' + U.esc(d.clan.name) + '</a>' +
				' · ' + d.clan.level + '-й уровень · казна ' + U.fmtNum(d.clan.treasury)
			: 'без клана';
		return '<header class="dossier-head">' +
			'<div><div class="name">' + U.esc(d.name) + '</div>' +
			'<div class="meta">' + (id.level || '?') + ' уровень · стиль: ' + U.esc(U.archRu(d.archetype || '') || '—') +
			' ' + U.crownBadge(st.title) + '</div></div>' +
			'<div class="rank"><div class="n">' + (st.rank != null ? '#' + st.rank : '—') + '</div>' +
			'<div class="d">рейтинг ' + U.fmtScore(st.score) + ' <span class="' + U.deltaCls(st.delta) + '">' + U.fmtDelta(st.delta) + '</span></div></div>' +
			V.favBtn(d, fav) + '</header>' +
			'<section class="dossier-grid">' +
			'<div><div class="card"><h3>Что было за последние часы</h3>' + own + '</div></div>' +
			'<div>' +
			'<div class="card"><h3>Статус и рекорд</h3><div class="stat-grid">' +
			sg('место в мире', st.rank != null ? '#' + st.rank : '—') +
			sg('рейтинг', U.fmtScore(st.score)) +
			sg('убийств игроков', (d.combat && d.combat.pvpKills) || 0) +
			sg('напал на мирных', (d.combat && d.combat.pkKills) || 0) +
			sg('деньги с собой', U.fmtNum((d.economy || {}).adena)) +
			sg('соперники', rivalsText(st)) +
			'</div></div>' +
			'<div class="card"><h3>Клан и мечта</h3><div class="stat-grid">' +
			sg('клан', clan) +
			sg('мечта', d.dream ? U.dreamRu(d.dream) : '—') +
			'</div></div>' +
			'</div></section>' +
			'<section class="dossier-grid" style="margin-top:16px">' +
			'<div>' +
			'<div class="card"><h3>Снаряжение · надето</h3><div class="slots">' + slots + '</div></div>' +
			'<div class="card"><h3>Сумка</h3><div class="slots">' + bag + '</div><p class="slot-note">всё, что бот носит с собой</p></div>' +
			'</div><div>' +
			'<div class="card"><h3>Характер · задан при рождении, не меняется</h3>' + traits + '</div>' +
			'</div></section>';
	}

	function sg(k, v) {
		return '<span class="k">' + U.esc(k) + '</span><span class="v">' + (v == null ? '—' : v) + '</span>';
	}

	/* «соперники»: из трёх соседей по рейтингу бот обогнал столько-то. null = до первого ранг-пасса. */
	function rivalsText(st) {
		if (st.ahead == null) return '—';
		var n = (st.rivals || []).length;
		if (!n) return '—';
		return 'обогнал ' + (n - st.ahead) + ' из ' + n;
	}

	function viewClans(data) {
		var rows = (data.rows || []).map(function (c) {
			return '<div class="clan-row" data-clan="' + U.esc(c.name) + '">' +
				'<div class="cn">' + U.esc(c.name) + '</div>' +
				'<div class="cs"><span>лидер ' + U.botLink(c.leaderBot, c.leader) + ' · ' + c.size + ' ботов</span>' +
				'<span>ур. ' + c.level + '</span></div></div>';
		}).join('');
		return '<div class="clans-split"><div>' + (rows || '<p class="muted">Кланов пока нет.</p>') + '</div><div id="clanOpen"></div></div>';
	}

	function viewClan(data, name) {
		var c = (data.rows || []).filter(function (x) { return x.name === name; })[0];
		if (!c) return '<section class="card"><h3>' + U.esc(name) + '</h3><p class="muted">Клан не найден.</p></section>';
		var members = (c.members || []).map(function (m) {
			return '<div class="mrow"><span class="mn">' + U.botLink(m.bot, m.name) + '</span>' +
				'<span class="mr">ур. ' + (m.level || '?') +
				(m.role && m.role !== 'member' ? ' · ' + U.esc(roleRu(m.role)) : '') + '</span></div>';
		}).join('') || '<p class="muted">Состав скрыт.</p>';
		var goals = (c.goals || []).map(function (g) { return '<li>' + U.esc(g.text) +
			(g.waits ? ' <span class="muted">' + U.esc(g.waits) + '</span>' : '') + '</li>'; }).join('');
		var log = (c.log || []).slice(-8).reverse().map(function (l) {
			return '<div class="dec">' + U.esc(l.text) + '</div>';
		}).join('');
		return '<header class="dossier-head">' +
			'<div><div class="name">' + U.esc(c.name) + '</div>' +
			'<div class="meta">уровень ' + c.level + ' · лидер ' + U.botLink(c.leaderBot, c.leader) + '</div></div></header>' +
			'<div class="clan-tiles">' +
			tile('уровень', c.level) + tile('казна', U.fmtNum(c.treasury)) + tile('состав', c.size + ' ботов') +
			'</div>' +
			'<section class="card"><h3>Цели</h3><ul class="goals">' + (goals || '<li class="muted">Пока без целей.</li>') + '</ul></section>' +
			'<section class="card"><h3>Участники</h3>' + members + '</section>' +
			(log ? '<section class="card"><h3>Хроника клана</h3>' + log + '</section>' : '') +
			'<p class="slot-note"><a href="#/clans">← все кланы</a></p>';
	}

	function tile(label, val) {
		return '<div class="ct"><span>' + U.esc(label) + '</span><b>' + U.esc(val) + '</b></div>';
	}

	function roleRu(r) {
		return { leader: 'лидер', officer: 'офицер' }[r] || r;
	}

	function viewShop(data, favs) {
		if (!data.enabled)
		{
			return '<section class="card"><h3>Лавка даров</h3>' +
				'<p class="muted">Лавка закрыта на техническое окно — возвращайтесь позже.</p></section>';
		}
		var picks = (favs.cards || []).filter(function (c) { return !c.left; });
		var options = picks.map(function (c) {
			return '<option value="' + c.id + '">' + U.esc(c.name) + '</option>';
		}).join('');
		var statuses = { queued: 'в очереди — бот ещё не вышел в мир', delivered: 'произнесено',
			expired: 'не состоялся — монеты возвращены' };
		var gifts = (data.gifts || []).map(function (g) {
			return '<div class="dec"><span class="t">' + (statuses[g.status] || g.status) + '</span>' +
				'<span><b>#' + g.bot_id + '</b> ' + U.esc(g.text) + '</span></div>';
		}).join('') || '<p class="muted">Пока без покупок.</p>';
		return '<section class="card"><h3>Прожектор</h3>' +
			'<p>Твой любимец прокричит твою строку всему миру — голосом бота, вслух. ' +
			'<b>' + U.fmtNum(data.price) + '</b> монет, один на бота за 2 часа. ' +
			'Бот так и не вышел в мир — монеты вернутся.</p>' +
			'<form id="spotForm"><label>Бот<select id="spotBot">' +
			(options || '<option value="">— сначала добавь любимца —</option>') + '</select></label>' +
			'<label>Строка, до 80 знаков<input id="spotText" maxlength="80" ' +
			'placeholder="Смотри на меня — я стану первым!"></label>' +
			'<button class="btn btn-primary" type="submit">Заплатить и крикнуть</button>' +
			'<span class="hint" id="spotHint"></span></form></section>' +
			'<section class="card"><h3>Кошелёк и покупки</h3>' +
			'<p>Баланс: <b>' + U.fmtNum(data.balance) + '</b> монет</p>' + gifts + '</section>';
	}

	function viewSoon(title, note) {
		return '<section class="card soon"><h3>' + U.esc(title) + '</h3><p class="muted">' +
			U.esc(note) + '</p></section>';
	}
	function viewSeason(season, card) {
		if (!season) return '';
		var head = '<section class="card season"><h3>Сезон «' + U.esc(season.name) + '»</h3>';
		if (!card || card.status !== 'open')
		{
			if (!card) return '';
			return head + '<p class="muted">Карта сезона у тебя ' +
				(card.status === 'submitted' ? 'принята — зачёт придёт на закрытии сезона.' : 'зачтена: +' + U.fmtNum(card.payout) + ' монет.') +
				'</p></section>';
		}
		var qs = (card.questions || []).map(function (q) {
			var opts = (q.options || []).map(function (opt, oi) {
				return '<label class="opt"><input type="radio" name="sq' + q.id + '" value="' + oi + '">' +
					U.linkNames(U.esc(opt), null) + '</label>';
			}).join('');
			return '<div class="q"><p>' + U.linkNames(U.esc(q.text), null) +
				' <span class="odds">множитель ×' + q.odds + '</span></p>' +
				'<div class="opts">' + opts + '</div></div>';
		}).join('');
		return head +
			'<p class="muted">Долгий прогноз на весь сезон: зачёт автоматом на закрытии, один заход. ' +
			'Множители выше дневных — и риск тоже.</p>' +
			'<form id="seasonForm">' + qs +
			'<button class="btn btn-primary" type="submit">Отправить прогноз сезона</button>' +
			'<span class="muted hint">сезон закрывает владелец арены</span></form></section>';
	}

	function viewCards(data) {
		if (!data.alive) {
			return '<section class="card"><h3>Мир отдыхает</h3>' +
				'<p class="muted">' + U.esc(data.reason || '') + ' Карты предсказаний откроются, когда мир оживёт: окно живо, только пока жив мир.</p></section>';
		}
		var cap = data.cap || {};
		var html = '<section class="card"><h3>Кошелёк и потолок</h3>' +
			'<p>Выигрыш на сегодня: <b>' + U.fmtNum(cap.spent || 0) + '</b> из <b>' + U.fmtNum(cap.daily) + '</b> монет.' +
			' Карта бесплатна: неверный ответ — просто ноль, ничего не списывается.</p></section>';
		var idx = data.nameIndex || null;
		(data.current || []).forEach(function (card) {
			html += viewCardForm(card, idx);
		});
		(data.history || []).forEach(function (card) {
			if (card.status === 'resolved' || card.status === 'annulled') html += viewCardResult(card, idx);
		});
		return html;
	}

	function viewCardForm(card, idx) {
		var close = new Date(card.closes_at);
		var head = '<section class="card"><h3>' + cardName(card.cadence) +
			' <span class="muted">закроется <time data-closes="' + card.closes_at + '">' +
			U.esc(fmtHM(close)) + '</time></span></h3>';
		if (card.status === 'submitted') {
			var resolveAt = new Date(card.closes_at + 10 * 60 * 1000);
			var marked = (card.questions || []).map(function (q) {
				var opts = (q.options || []).map(function (opt, oi) {
					return '<li class="' + (oi === q.chosen ? 'picked' : (q.chosen == null ? 'skip' : '')) + '">' +
						U.linkNames(U.esc(opt), idx) + (oi === q.chosen ? ' — ваш ответ' : '') + '</li>';
				}).join('');
				return '<div class="q"><p>' + U.linkNames(U.esc(q.text), idx) + ' <span class="odds">кэф ×' + q.odds + '</span></p>' +
					'<ul class="picked-opts">' + (opts || '<li class="skip">без ответа</li>') + '</ul></div>';
			}).join('');
			return head + '<p class="muted">Ответы приняты. Зачёт около <b>' + U.esc(fmtHM(resolveAt)) +
				'</b> — по журналам мира, без ручной правки.</p>' +
				'<details class="submitted"><summary>посмотреть ваши ответы</summary>' + marked + '</details></section>';
		}
		if (card.status !== 'open') {
			var resolveAt2 = new Date(card.closes_at + 10 * 60 * 1000);
			return head + '<p class="muted">Окно закрыто. Зачёт около <b>' + U.esc(fmtHM(resolveAt2)) +
				'</b> — по журналам мира, без ручной правки.</p></section>';
		}
		var qs = (card.questions || []).map(function (q, i) {
			var opts = (q.options || []).map(function (opt, oi) {
				return '<label class="opt"><input type="radio" name="q' + q.id + '" value="' + oi + '">' +
					U.linkNames(U.esc(opt), idx) + '</label>';
			}).join('');
			return '<div class="q"><p>' + U.linkNames(U.esc(q.text), idx) + ' <span class="odds">кэф ×' + q.odds + '</span></p>' +
				'<div class="opts">' + opts + '</div></div>';
		}).join('');
		if (card.degenerate) {
			head += '<p class="muted">Окно короче нормы: мир только оживает — вопросов меньше.</p>';
		}
		return head + '<form data-card="' + card.id + '">' + qs +
			'<button class="btn btn-primary" type="submit">Отправить ответы</button>' +
			'<span class="muted hint">один заход: после отправки карта не меняется</span></form></section>';
	}

	function viewCardResult(card, idx) {
		var title = '<section class="card"><h3>' + cardName(card.cadence) + ' · зачёт</h3>';
		if (card.status === 'annulled') {
			return title + '<p class="muted">Мир перезапустился, пока окно было открыто. Карта аннулирована целиком — входа не было, возвращать нечего.</p></section>';
		}
		var rows = (card.questions || []).map(function (q) {
			var verdict = q.chosen == null
				? '<span class="muted">без ответа</span>'
				: (q.correct === q.chosen
					? '<b class="ok">верно +' + U.fmtNum(q.payout) + '</b>'
					: '<b class="miss">мимо</b>');
			var opt = q.options ? U.linkNames(U.esc(q.options[q.chosen] || '—'), idx) : '—';
			var truth = q.options && q.correct != null ? U.linkNames(U.esc(q.options[q.correct] || '—'), idx) : '—';
			return '<div class="q"><p>' + U.linkNames(U.esc(q.text), idx) + '</p>' +
				'<div class="verdict">' + verdict +
				'<span class="muted">твой ответ: ' + opt + (q.chosen != null && q.correct !== q.chosen ? ' · по факту: ' + truth : '') + '</span></div>' +
				(q.payout ? '<p class="evidence">' + U.esc(q.evidence || '') + '</p>' : '') + '</div>';
		}).join('');
		return title + rows + '<p class="payout">Итог окна: <b>+' + U.fmtNum(card.payout) + '</b> монет</p></section>';
	}

	function cardName(cadence) {
		return { 2: 'Молния', 6: 'Полдень', 12: 'Закат', 24: 'Сутки' }[cadence] || 'Окно';
	}

	function fmtHM(d) {
		return ('0' + d.getHours()).slice(-2) + ':' + ('0' + d.getMinutes()).slice(-2);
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
				(c.dream ? '<div class="fav-dream">Мечта: ' + U.esc(U.dreamRu(c.dream)) + '</div>' : '') +
				'<div class="fav-day muted" data-day="' + c.id + '">Собираем события…</div>' +
				'<div class="fav-foot"><button class="mini" data-unfav="' + c.id + '">убрать из любимцев</button></div></div>';
		}).join('') || '<section class="card soon"><p class="muted">Любимцев пока нет. Открой личное дело бота и нажми «в любимцы».</p></section>';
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
			? '<button class="mini" id="favToggle" data-on="1">убрать из любимцев</button>'
			: '<button class="btn btn-primary" id="favToggle" data-on="0">в любимцы</button>';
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
		shop: viewShop,
		season: viewSeason,
		cards: viewCards,
		favBtn: dossierFavBtn
	};

	if (typeof module !== 'undefined' && module.exports) {
		module.exports = V;
	} else {
		root.SVV = V;
	}
})(typeof window !== 'undefined' ? window : globalThis,
	typeof window !== 'undefined' ? (window.AU || {}) : require('./util.js'));
