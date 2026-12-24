"""Сборка SPA «Арены»: concat src → один dist/index.html (inline CSS+JS).

    python service/spectator/web/build.py          # сборка
    python service/spectator/web/build.py --check   # гейт: dist свежий?

Сборка детерминирована (конкатенация без трансформаций), поэтому
«dist в репо + --check в run_all.sh» — тот же паттерн, что ini-defaults.
"""

import os
import sys

WEB = os.path.dirname(os.path.abspath(__file__))
SRC = os.path.join(WEB, 'src')
DIST = os.path.join(WEB, 'dist', 'index.html')

ORDER = ('util.js', 'views.js', 'app.js')

TEMPLATE = """<!DOCTYPE html>
<html lang="ru">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Арена — наблюдатель мира</title>
<link rel="icon" href="data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 32 32'%3E%3Crect width='32' height='32' rx='7' fill='%234f46e5'/%3E%3Ctext x='16' y='22' font-size='15' font-weight='700' font-family='-apple-system,sans-serif' fill='white' text-anchor='middle'%3E%D0%90%3C/text%3E%3C/svg%3E">
<style>
{css}
</style>
</head>
<body>
<div class="app">
<aside class="rail">
	<div class="logo">AR<span>E</span>NA</div>
	<nav class="nav" id="nav">
		<button data-view="world" data-go="#/world"><span class="glyph">◉</span>Мир сейчас</button>
		<button data-view="ladder" data-go="#/ladder/B"><span class="glyph">≡</span>Лестница мира</button>
		<button data-view="clans" data-go="#/clans"><span class="glyph">⚑</span>Кланы мира</button>
		<button id="navStable" data-view="stable" data-go="#/login"><span class="glyph">♡</span>Мой стабиль</button>
		<button data-view="cards" data-go="#/soon/cards"><span class="glyph">✦</span>Карта «Полдень»</button>
		<button data-view="shop" data-go="#/soon/shop"><span class="glyph">✧</span>Лавка даров</button>
	</nav>
	<div class="rail-foot" id="railFoot">
		<div class="avatar">?</div>
		<div><div class="who">гость</div><div class="role"><a href="#/login">войти</a></div></div>
	</div>
</aside>
<main class="main">
	<header class="topbar">
		<h1 id="viewTitle">Мир сейчас</h1>
		<div class="spacer"></div>
		<span id="pulse" class="live-pill" title="Свежесть событий мира"><span class="live-dot"></span><span id="pulseTxt">проверяем…</span></span>
		<div class="wallet" id="wallet">кошелёк <b>—</b></div>
	</header>
	<div id="main"><p class="muted">Читаем мир…</p></div>
	<footer class="ticker"><span class="tag">ЭФИР МИРА</span><div class="feed" id="tickerFeed"><span class="tick muted">события на подходе…</span></div></footer>
</main>
</div>
<script>
{js}
</script>
</body>
</html>
"""


def build_text():
	css = open(os.path.join(SRC, 'style.css'), encoding='utf-8').read()
	js = '\n\n'.join(open(os.path.join(SRC, name), encoding='utf-8').read() for name in ORDER)
	return TEMPLATE.format(css=css, js=js)


def main():
	text = build_text()
	if '--check' in sys.argv:
		try:
			fresh = open(DIST, encoding='utf-8').read() == text
		except OSError:
			fresh = False
		if not fresh:
			print('dist/index.html is stale: rebuild with service/spectator/web/build.py')
			return 1
		print('dist fresh')
		return 0
	os.makedirs(os.path.dirname(DIST), exist_ok=True)
	with open(DIST, 'w', encoding='utf-8') as fh:
		fh.write(text)
	print('built %s (%d bytes)' % (DIST, len(text)))
	return 0


if __name__ == '__main__':
	raise SystemExit(main())
