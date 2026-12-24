"""Лента досье: драма всегда видна, рутина добирает остаток.

Движок пишет 5-10 строк рутины на бота в минуту («Keeps hunting. Put off…»
каждый пасс, магазины, AFK), а драму — изредка. «12 самых новых без
приоритета» хоронит килл десяти минут назад за капом (живой случай 24-12:
Draomir «Was killed by Eildordoth» в 16:13 вытеснен к 16:14). Правило ленты:
драматические события (убийства, смерти, PK, заточка, сломы, боссы, мечты)
гарантированно в кадре и сверху; повторы схлопываются; взрыв заточки по
одному предмету сворачивается к максимуму (+1..+3 → одна строка «до +3»).

Драматические строки движка конечны и шаблонны — переводятся детерминированно
(без LLM). Рутина остаётся как есть: её локализация — ведра SP-R5.
"""

import re

from ..domain.cards import dream_explain

# Конечные шаблоны драмы движка (ColdLife/ColdBody). Порядок важен: первыми
# более узкие.
_PATTERNS = [
	('death', re.compile(r'^Was killed by (.+?) \(a bot\) \((\d+)x\)')),
	('pk', re.compile(r'^Killed a player unflagged: a PK, karma ([\d,]+), PK count (\d+)')),
	('camp', re.compile(r'^Waits here for (.+?) to come back \(killed it (\d+)x\)')),
	('revenge', re.compile(r'^Went after (.+?), who killed it: revenge')),
	('broke', re.compile(r'^Its (.+?) broke trying for \+(\d+)(?: and left ([\d,]+) crystals)?')),
	('enchant', re.compile(r'^Enchanted its (.+?) to \+(\d+)$')),
	('scrolls', re.compile(r'^Bought (\d+) enchant scroll\(s\)')),
	('boss', re.compile(r'^Killed (.+?) with a party of (\d+)\.')),
	('dream', re.compile(r'^Dream fulfilled: (.+)$')),
	('died', re.compile(r'^Died in (.+?) while hot and went back to')),
	('guards', re.compile(r'^Died fighting the town guards and lost ([\d,]+) exp')),
]


def classify(text):
	"""(класс драмы, match) по сырой строке движка; (None, None) для рутины."""
	for kind, rx in _PATTERNS:
		m = rx.match(text or '')
		if m:
			return kind, m
	return None, None


def translate(text):
	"""Драматическая строка движка → русский. Рутина возвращается как есть."""
	kind, m = classify(text)
	if kind is None:
		return text
	if kind == 'death':
		times = int(m.group(2))
		return 'Убит: %s' % m.group(1) + ((' (в %d-й раз)' % times) if times > 1 else '')
	if kind == 'pk':
		return 'Убил мирного игрока (PK): карма %s, всего PK %s' % (m.group(1), m.group(2))
	if kind == 'camp':
		return 'Караулит возвращения %s (убил его %s раз)' % (m.group(1), m.group(2))
	if kind == 'revenge':
		return 'Шёл за %s — месть (и был убит)' % m.group(1)
	if kind == 'broke':
		tail = ' (выпало %s кристаллов)' % m.group(3).replace(',', '') if m.group(3) else ''
		return 'Сломал %s на попытке +%s%s' % (m.group(1), m.group(2), tail)
	if kind == 'enchant':
		return 'Заточил %s до +%s' % (m.group(1), m.group(2))
	if kind == 'scrolls':
		return 'Купил %s свитков заточки' % m.group(1)
	if kind == 'boss':
		return 'Убил босса %s группой из %s' % (m.group(1), m.group(2))
	if kind == 'dream':
		explained = dream_explain(m.group(1))
		ru = explained.split(' — ', 1)[1] if ' — ' in explained else explained
		return 'Мечта сбылась: %s' % ru
	if kind == 'died':
		return 'Погиб в %s' % m.group(1)
	if kind == 'guards':
		return 'Убит стражами города (−%s опыта)' % m.group(1).replace(',', '')
	return text


def dossier_feed(events, cap=12):
	"""События бота (контракт SP-R2, старые→новые) → лента досье.

	Гарантии: драма в кадре независимо от глубины рутины; одинаковые строки
	рутины схлопываются (остаётся самая новая); взрыв заточки одного
	предмета сворачивается к максимуму. Порядок: драма (новые сверху),
	затем рутина (новые сверху). Драма получает drama и русский text.
	"""
	dramatic, routine = [], []
	seen_text, seen_drama, seen_enchant = set(), set(), set()
	for ev in reversed(events):  # новые сверху
		text = ev.get('text') or ''
		kind, m = classify(text)
		if kind == 'enchant':
			if m.group(1) in seen_enchant:
				continue  # +1..+N одного предмета: остаётся самая новая (макс)
			seen_enchant.add(m.group(1))
			dramatic.append(_dramatized(ev, kind))
			continue
		if kind is not None:
			if text in seen_drama:
				continue  # движок пере-эмитит исполненную мечту каждый пасс
			seen_drama.add(text)
			dramatic.append(_dramatized(ev, kind))
			continue
		if text in seen_text:
			continue  # повтор рутины — оставляем самый новый
		seen_text.add(text)
		routine.append(ev)
	return (dramatic[:cap] + routine)[:cap]  # порядок обхода: новые сверху


def _dramatized(ev, kind):
	out = dict(ev)
	out['drama'] = kind
	out['text'] = translate(ev.get('text') or '')
	return out
