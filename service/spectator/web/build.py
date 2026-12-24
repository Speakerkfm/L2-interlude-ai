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
<style>
{css}
</style>
</head>
<body>
<header class="top">
	<h1>Арена</h1>
	<span id="pulse" class="pulse" title="Арена: проверяем здоровье…"></span>
	<nav>
		<button data-view="world" data-go="#/world">Мир</button>
		<button data-view="ladder" data-go="#/ladder/B">Лестница</button>
		<button data-view="clans" data-go="#/clans">Кланы</button>
		<button id="navAuth" data-view="favorites" data-go="#/login">Вход</button>
		<button data-view="cards" data-go="#/soon/cards">Карты</button>
		<button data-view="shop" data-go="#/soon/shop">Лавка</button>
	</nav>
</header>
<main id="main"><p class="muted">Читаем мир…</p></main>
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
