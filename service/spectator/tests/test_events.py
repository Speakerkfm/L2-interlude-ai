"""Лента досье: драма гарантированно в кадре, повторы и взрывы заточки схлопываются.

Живой кейс 24-12: килл Draomir (16:13) вытеснялся за кап 12 рутиной к 16:14 —
лента без приоритета прятала PvP/PK и заточку. Здесь пинируем правило:
драма сверху, рутина добирает, +1..+N одного предмета → одна строка «до +N».
"""

import os

from service.spectator.arena.events.feed import classify, dossier_feed, translate


def _ev(t, text, subject=24):
	return {'v': 1, 't': t, 'sim': 'x', 'subject': subject, 'subjectName': 'X',
	        'kind': 'hunting', 'zone': None, 'text': text, 'boot': 7}


def test_kill_buried_under_routine_surfaces_first():
	"""Килл старше 30 строк рутины всё равно первый в кадре."""
	events = [_ev(1_000 + i, 'Keeps hunting. Put off: wants a better chest no.%d' % i) for i in range(30)]
	events = [_ev(900, 'Was killed by Eildordoth (a bot) (2x): remembers it')] + events
	feed = dossier_feed(events)
	assert feed[0]['drama'] == 'death'
	assert feed[0]['text'] == 'Убит: Eildordoth (в 2-й раз)'
	assert len(feed) == 12  # драма + 11 свежих строк рутины
	assert feed[1]['t'] == 1_029 and feed[-1]['t'] == 1_019  # рутина — новые сверху


def test_routine_duplicates_collapse_to_newest():
	events = [
		_ev(100, 'Keeps hunting. Put off: wants a better chest'),
		_ev(200, 'Keeps hunting. Put off: wants a better chest'),
		_ev(300, 'Opened a private store in Dion selling Animal Bone'),
	]
	feed = dossier_feed(events)
	assert len(feed) == 2
	assert sorted(e['t'] for e in feed) == [200, 300]  # дубль 100 схлопнулся, 200 жив


def test_enchant_burst_collapses_to_max_per_item():
	events = [
		_ev(100, 'Enchanted its Mithril Tunic to +1'),
		_ev(101, 'Enchanted its Mithril Tunic to +2'),
		_ev(102, 'Enchanted its Mithril Tunic to +3'),
		_ev(103, 'Enchanted its Rip Gauntlets to +1'),
	]
	feed = dossier_feed(events)
	enchant_lines = [e['text'] for e in feed if e.get('drama') == 'enchant']
	assert enchant_lines == ['Заточил Rip Gauntlets до +1', 'Заточил Mithril Tunic до +3']


def test_translations_of_every_dramatic_pattern():
	cases = [
		('Was killed by Mormir (a bot) (1x): remembers it', 'Убит: Mormir'),
		('Killed a player unflagged: a PK, karma 720, PK count 1',
		 'Убил мирного игрока (PK): карма 720, всего PK 1'),
		('Waits here for Draomir to come back (killed it 2x)',
		 'Караулит возвращения Draomir (убил его 2 раз)'),
		('Went after Sylidil, who killed it: revenge', 'Шёл за Sylidil — месть (и был убит)'),
		('Its Rip Gauntlets broke trying for +4 and left 2,500 crystals',
		 'Сломал Rip Gauntlets на попытке +4 (выпало 2500 кристаллов)'),
		('Its Staff of Life broke trying for +5',
		 'Сломал Staff of Life на попытке +5'),
		('Bought 24 enchant scroll(s) (item 956) in Dion (0 from the trader\'s stock, 24 from the vendor) to take its gear to the safe level, for 144,000 adena',
		 'Купил 24 свитков заточки'),
		('Killed Lord Ishka with a party of 6. Its share: 1 drops',
		 'Убил босса Lord Ishka группой из 6'),
		('Dream fulfilled: Out-level the rival at 45',
		 'Мечта сбылась: догнать своего соперника: прокачаться до 45-го уровня'),
		('Died in Cruma Tower: Area 9 while hot and went back to Dion to recover',
		 'Погиб в Cruma Tower: Area 9'),
		('Died fighting the town guards and lost 260,956 exp. Recovers in Aden',
		 'Убит стражами города (−260956 опыта)'),
	]
	for raw, ru in cases:
		assert classify(raw)[0] is not None, raw
		assert translate(raw) == ru, raw


def test_routine_stays_raw_and_last():
	feed = dossier_feed([
		_ev(100, 'Keeps hunting. Put off: wants a better chest'),
		_ev(200, 'Was killed by Ithgar (a bot) (1x): remembers it'),
	])
	assert feed[0]['drama'] == 'death'
	assert feed[1].get('drama') is None
	assert feed[1]['text'] == 'Keeps hunting. Put off: wants a better chest'


def test_dream_reemissions_collapse():
	"""Движок пере-эмитит исполненную мечту каждый пасс — остаётся самая новая."""
	events = [
		_ev(100, 'Dream fulfilled: Out-level the rival at 52'),
		_ev(200, 'Dream fulfilled: Out-level the rival at 52'),
		_ev(300, 'Dream fulfilled: Out-level the rival at 53'),
	]
	feed = dossier_feed(events)
	dreams = [e['text'] for e in feed if e.get('drama') == 'dream']
	assert dreams == ['Мечта сбылась: догнать своего соперника: прокачаться до 53-го уровня',
	                  'Мечта сбылась: догнать своего соперника: прокачаться до 52-го уровня']


def test_cap_respected_with_many_dramatic_rows():
	events = [_ev(i, 'Was killed by Killer%d (a bot) (1x): remembers it' % i) for i in range(20)]
	assert len(dossier_feed(events)) == 12  # разные смерти — кап держит
