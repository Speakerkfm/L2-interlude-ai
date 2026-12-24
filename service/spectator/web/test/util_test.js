/* L3: чистые хелперы UI под node — паттерн tests/js/*_test.js.
   Гоняется голым node, без сети и без DOM. */

const assert = require('assert');
const U = require('../src/util.js');
const V = require('../src/views.js');

assert.strictEqual(U.esc('<b x="1">&\''), '&lt;b x=&quot;1&quot;&gt;&amp;&#39;');
assert.strictEqual(U.fmtNum(2531000), '2 531 000');
assert.strictEqual(U.fmtNum(2000000), '2 000 000');
assert.strictEqual(U.fmtNum(1500), '1 500');
assert.strictEqual(U.fmtNum(1000), '1 000');
assert.strictEqual(U.fmtNum(42), '42');
assert.strictEqual(U.fmtNum(null), '—');
assert.strictEqual(U.dreamRu('Take its weapon to +1'), 'Take its weapon to +1 — заточить своё оружие до +1');
assert.ok(U.dreamRu('Out-level the rival at 45').indexOf('— догнать своего соперника: прокачаться до 45-го уровня') > 0);
assert.strictEqual(U.dreamRu('Join a clan'), 'Join a clan — вступить в клан');
assert.strictEqual(U.dreamRu('Strange unknown dream'), 'Strange unknown dream'); // без паттерна — как есть
assert.strictEqual(U.dreamRu(null), null);
const ln = U.linkNames('Сбудется ли мечта Rhadoth в этом окне?', { Rhadoth: 5 });
assert.ok(ln.indexOf('href="#/dossier/5"') > 0 && ln.indexOf('>Rhadoth</a>') > 0);
assert.strictEqual(U.linkNames('имён нет', null), 'имён нет');
assert.strictEqual(U.itemRu('Earring of Strength'), 'Серьга силы');
assert.strictEqual(U.itemRu('Mithril Banded Gaiters'), 'Мифриловые Наборные Набедренники');
assert.strictEqual(U.itemRu('Shadow Item: Pa\'agrian Sword'), 'Теневой предмет: Меч pa\'agrian');
assert.strictEqual(U.itemRu('Plated Leather'), 'Пластинчатая Кожа');
assert.strictEqual(U.itemRu('Leather Tunic'), 'Кожаная Туника');
assert.strictEqual(U.itemRu('Blessed Spiritshot: C-Grade'), 'Благословенный Заряд Души грейда C');
assert.strictEqual(U.itemRu('Hoplon'), 'Hoplon'); // имя собственное — как есть
assert.strictEqual(U.fmtScore(0.8747), '0.87');
assert.strictEqual(U.fmtDelta(3), '↑3');
assert.strictEqual(U.fmtDelta(-2), '↓2');
assert.strictEqual(U.fmtDelta(0), '');
assert.strictEqual(U.deltaCls(1), 'up');
assert.strictEqual(U.deltaCls(-1), 'down');

const gS = U.gradeBadge('S');
assert.ok(gS.includes('gletter') && gS.includes('S'));
assert.ok(U.gradeBadge(null).includes('grade-none'));
assert.strictEqual(U.crownBadge(null), '');
assert.ok(U.crownBadge('Champion').includes('Чемпион'));
assert.strictEqual(U.archRu('WARLORD'), 'завоеватель');
assert.strictEqual(U.titleRu('Dreadful'), 'Гроза');

const slot = U.slotHtml({ itemId: 12345, enchant: 4, count: 1, loc: 'PAPERDOLL' });
assert.ok(slot.includes('+4') && slot.includes('2345'));
assert.ok(U.slotHtml(null).includes('empty'));

/* иконки: известный предмет -> атлас и имя, неизвестный -> короткий id */
U.setItems({ '10': ['Dagger', 1833] }); // 1833 = 64*28 + 41 -> col 41, row 28, тайл 48px = рамка слота
const withIcon = U.slotHtml({ itemId: 10, enchant: 0, count: 1, loc: 'PAPERDOLL' });
assert.ok(withIcon.includes('slot icon') && withIcon.includes('Dagger'));
assert.ok(withIcon.includes('background-position:-1968px -1344px'), 'позиция тайла: ' + withIcon);
assert.ok(withIcon.includes('background-size:3072px'), 'масштаб атласа: ' + withIcon);
assert.ok(U.slotHtml({ itemId: 999999, count: 1, loc: 'INVENTORY', enchant: 0 }).includes('slot empty'));

/* кросслинки */
assert.ok(U.botLink(7, 'Ael').includes('href="#/dossier/7"'));
assert.ok(U.botLink(null, 'Ael').startsWith('Ael'));

const bar = U.traitBar('ambition', 120);  // кламп к 100
assert.ok(bar.includes('width:100%') && bar.includes('>100<'));

/* вьюхи: строки, не DOM */
const world = V.world({ pvp24: 108, pk24: 4, bootEvents: { dreams24: 111 }, crowns: [{ title: 'Champion', name: 'X', note: 'top' }], statusRace: { top: [{ name: 'A', score: 0.9 }] } }, [{ sim: '2026-12-24 15:00:00', subjectName: 'B', text: 'did it' }]);
assert.ok(world.includes('PvP за 24ч') && world.includes('108') && world.includes('did it'));
assert.ok(world.includes('Чемпион'));

const ladder = V.ladder({ grades: { B: 2 }, rows: [{ id: 1, name: 'Bot', grade: 'B', place: 1, score: 0.9, delta: 2, level: 55, adena: 900000, title: 'Champion', zone: 'Cruma' }] }, 'B');
assert.ok(ladder.includes('data-grade="B"') && ladder.includes('Bot') && ladder.includes('data-bot="1"'));
assert.ok(ladder.includes('Чемпион') && ladder.includes('Cruma'));

const emptyLadder = V.ladder({ grades: {}, rows: [] }, 'S');
assert.ok(emptyLadder.includes('никого'));

const d = V.dossier({ id: 1, name: 'Bot', identity: { grade: 'B', level: 55 }, status: { rank: 1, score: 0.9, delta: 1, title: null }, archetype: 'WARLORD', dream: 'Join a clan', traits: { ambition: 50 }, combat: { pvpKills: 3, pkKills: 1 }, economy: { adena: 100 }, clan: null, gear: { paperdoll: [] }, inventory: [{ itemId: 57, count: 900, loc: 'INVENTORY', enchant: 0 }] });
assert.ok(d.includes('завоеватель') && d.includes('мечта') && d.includes('3') && d.includes('Сумка'));

const clans = V.clans({ rows: [{ name: 'K', level: 2, leader: 'L', size: 10, tithe: 5, treasury: 1000000, goals: [{ text: 'reach clan level 3' }] }] });
assert.ok(clans.includes('лидер') && clans.includes('data-clan="K"'));
const clanRow = V.clans({ rows: [{ name: 'K', level: 2, leader: 'L', leaderBot: 9, size: 10, tithe: 5, treasury: 1000000, goals: [] }] });
assert.ok(clanRow.includes('data-clan="K"') && clanRow.includes('href="#/dossier/9"'));

const clanCard = V.clan({ rows: [{ name: 'K', level: 2, leader: 'L', leaderBot: 9, size: 10, tithe: 5, treasury: 1000000, ambition: 3, goals: [{ text: 'reach clan level 3', waits: 'waits SP' }], members: [{ bot: 3, name: 'M', level: 40, role: 'officer', mood: 40, moodWhy: 'few friends' }], log: [{ at: 1, text: 'New goal' }] }] }, 'K');
assert.ok(clanCard.includes('href="#/dossier/9"') && clanCard.includes('офицер') && clanCard.includes('New goal'));
assert.ok(V.clan({ rows: [] }, 'Nope').includes('не найден'));

/* SP-1: стабиль, auth, кнопка стойла */
const stable = V.stable({ cards: [
	{ id: 1, name: 'Bot1', level: 55, grade: 'B', rank: 5, delta: 2, title: 'Veteran', dream: 'own +4' },
	{ id: 2, left: true },
] }, { login: 'fan', balance: 1000 });
assert.ok(stable.includes('href="#/dossier/1"') && stable.includes('Ветеран') && stable.includes('покинул мир'));
assert.ok(stable.includes('fan') && stable.includes('1 000'));

const authLogin = V.auth('login');
assert.ok(authLogin.includes('Вход') && authLogin.includes('authLogin'));
const authErr = V.auth('register', 'логин уже занят');
assert.ok(authErr.includes('логин уже занят') && authErr.includes('Зарегистрироваться'));

const favBtn = V.favBtn({}, true);
assert.ok(favBtn.includes('убрать') && favBtn.includes('data-on="1"'));
assert.ok(V.favBtn({}, false).includes('в любимцы'));      // залогинен, ещё не в любимцах
assert.strictEqual(V.favBtn({}, undefined), '');            // не залогинен — кнопки нет
console.log('spectator ui test: OK');
