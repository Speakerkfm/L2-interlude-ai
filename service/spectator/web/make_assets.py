#!/usr/bin/env python3
"""Собирает ассеты предметов «Арены» из движковых данных.

Читает dist/game/data/stats/items/*.xml (id, name) и готовый атлас
tools/l2admin/item-icons.js (id -> место на листе item-icons.webp),
копирует атлас и пишет service/spectator/web/assets/items.json:
{"<itemId>": [имя, индекс на листе], ...} — индекс -1 = иконки нет.

Запуск: python3 service/spectator/web/make_assets.py (после build_item_icons.py).
Артефакты коммитятся: assets/item-icons.webp, assets/items.json.
"""
import json
import os
import re
import shutil

HERE = os.path.dirname(os.path.abspath(__file__))
GAME = os.path.normpath(os.path.join(HERE, "..", "..", "..", "L2J_Mobius_CT_0_Interlude github"))
ITEMS_DIR = os.path.join(GAME, "dist", "game", "data", "stats", "items")
L2ADMIN = os.path.join(GAME, "tools", "l2admin")
ASSETS = os.path.join(HERE, "assets")

ITEM_RE = re.compile(r'<item id="(\d+)"[^>]*name="([^"]+)"[^>]*>')
LAYOUT_RE = re.compile(r'window\.LP_ITEM_ICONS\s*=\s*(\{.*\});', re.S)


def main():
    icons = {}
    with open(os.path.join(L2ADMIN, "item-icons.js"), encoding="utf-8") as f:
        m = LAYOUT_RE.search(f.read())
        if not m:
            raise SystemExit("tools/l2admin/item-icons.js: LP_ITEM_ICONS не найден")
        icons = {int(k): v for k, v in json.loads(m.group(1))["ids"].items()}

    items = {}
    for name in sorted(os.listdir(ITEMS_DIR)):
        if not name.endswith(".xml"):
            continue
        with open(os.path.join(ITEMS_DIR, name), encoding="utf-8") as f:
            for it in ITEM_RE.finditer(f.read()):
                iid = int(it.group(1))
                items[iid] = [it.group(2), icons.get(iid, -1)]

    os.makedirs(ASSETS, exist_ok=True)
    shutil.copy(os.path.join(L2ADMIN, "item-icons.webp"), os.path.join(ASSETS, "item-icons.webp"))
    with open(os.path.join(ASSETS, "items.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump({str(k): v for k, v in sorted(items.items())}, f, ensure_ascii=False, separators=(",", ":"))
    have = sum(1 for v in items.values() if v[1] >= 0)
    print(f"{len(items)} предметов, {have} с иконкой -> {os.path.relpath(ASSETS, HERE)}/items.json")


if __name__ == "__main__":
    main()
