# Wi 5.4 — Дашборд владельца (§14.2)

Статус: SPEC (самосогласовано под делегацией; ретроспективное ревью на REPORT-гейте).

## Отклонение (данные сборки приоритетны, §0.1 п.7)

TDD §14.2 предполагает вкладку в «веб-админке Living Worlds» — в форке
L2J_Mobius_CT_0_Interlude веб-админки НЕТ (проверено поиском по java/ и dist/).
Дашборд доставляется standalone: генератор `scripts/gen-dashboard.py` →
самодостаточный `docs/dashboard/index.html` из наблюдательных источников
(БД dev-схемы + jsonl-журналы). Admin-only: размещение в docs/, не в
игровых данных; ядро не трогается.

## Состав страницы (§14.2 mapped)

1. **KPI-панель**: pvp_incidents/h, pk_skirmishes_24h, mass_battles_24h,
   active_wars, gini + алерт > 0.45, player_kill_share (алерт 40%),
   m0 (§11), p95 L0 из BotAi-ticks.txt (+ бюджет 8 мс).
2. **Список войн с историями**: clan_wars + council_decision rationale
   (последние N решений: точка, вердикт, confidence, rationale-цитата).
3. **Карта горячих зон**: якоря × события (таблица топ-ZONE_ENTER + счётчики
   стычек по spot из war_event).
4. **Расход токенов**: llm_call_log агрегат (вызовы/токены/ошибки за 24 ч,
   доля fallback).
5. **Лог решений**: последние council_decision строки.
6. Заголовок: время генерации, источник, версия коммита.

## AC

- **AC1**: `python3 scripts/gen-dashboard.py` на dev-схеме завершается 0,
  `docs/dashboard/index.html` существует, самодостаточен (нет внешних
  fetch/src кроме data:).
- **AC2**: HTML содержит секции: kpi, wars, zones, tokens, decisions;
  числовые значения ненулевые там, где данные есть (war_event > 0 строк).
- **AC3 (verify-dashboard.sh)**: генерация + греп секций + свежесть
  (mtime ≤ 60 с) + хирургичность (java diff = botai/** only, конфиги чистые).
- **AC4**: README-строка в docs/dashboard/ как пользоваться (владелец).

## Не входит

Живая лента ≤ 1 с (§14.4) — Wi 5.5 «Хроника мира» (--watch-режим).
