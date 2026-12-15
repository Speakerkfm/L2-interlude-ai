# Wi [PHASE-1.7] event-bus
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «Внутренняя шина событий»
**Зависимости:** Wi 1.2–1.6 (источники событий)
**Статус:** скоп согласован владельцем (форма ревью 1.6; без моста к EventDispatcher сборки — Фаза 2).

**Цель:** game-free внутренняя шина событий ботая: публикации из адаптера/FSM-пути (kill-attribution, death, focus-change, retreat, regroup, pursue-start/break, target-switch, potion), подписчики-счётчики для метрик фазы (Wi 1.8: события/мин, инциденты) и файловый журнал `BotAi-events.jsonl` с ротацией по размеру.

**Дизайн-решения:**
- **`events/BotEventBus`** (game-free): `publish(BotEvent)` / `subscribe(BotEventType, Consumer<BotEvent>)`; синхронная доставка в потоке публикатора (тиков мало, буфер не нужен); исключение подписчика изолируется (урок ростера: падение подписчика не убивает шину), счётчик ошибок доставки; per-type счётчики + `Map<BotEventType,long> snapshot()`;
- **`events/BotEventType`** (enum): KILL, DEATH, FOCUS_CHANGE, TARGET_SWITCH, RETREAT, REGROUP, PURSUE_START, PURSUE_BREAK, POTION;
- **`events/BotEvent`** (record): type, botId, atMs, targetId (0 если нет), double поле `meta` (например доля HP) — плоско и скучно, JSON-строка формируется `toJson()` (game-free, тестируемо);
- **Журнал**: подписчик в BotAiBootstrap пишет jsonl-строки в `log/BotAi-events.jsonl`, буферизованный Writer с flush по таймеру 5 с; ротация: при превышении `eventLogMaxBytes` (дефолт 10 МБ) файл переименовывается в `.1` (одна генерация, скучно); флаг `eventLogEnabled` (дефолт True — журналирование входит в наблюдаемость фазы);
- **Источники (адаптер)**: DEATH — переход FSM в DEAD; RETREAT/REGROUP — переходы; PURSUE_START/BREAK — там, где сейчас INFO-логи; FOCUS_CHANGE — смена `_intendedTargetId`; TARGET_SWITCH — overkill-переназначение; POTION — исполнитель зелий; KILL — атрибуция: цель intended найдена мёртвой в скане после атак (приближение; точная атрибуция урона — Фаза 2 через мост к EventDispatcher);
- **Метрики**: строка в экспорт-таймере: «BotAi events: RETREAT=n REGROUP=n PURSUE_START=n …» — сырьё DoD Wi 1.8.

**Anti-scope:** мост к EventDispatcher/Containers сборки (ядро не трогаем — Фаза 2, отдельное решение), персист событий в БД, LLM-каналы.

**Критерии приёмки (проверяемые):**
1. Красный до: `tests/java/EventBusTest` не компилируется; `scripts/verify-events.sh` падает.
2. `EventBusTest`: доставка по типу (фильтр), порядок в рамках одного потока, изоляция падающего подписчика (счётчик ошибок растёт, остальные получают), снапшот счётчиков, без подписчиков — no-op, конкурентная публикация (2 потока × N) без потерь счётчика, `BotEvent.toJson()` — валидная JSON-строка с полями type/botId/atMs/targetId/meta.
3. Стенд: ASSIST-смоук 10 мин: `BotAi-events.jsonl` существует, ≥100 строк, ≥4 различных type в файле, строка «BotAi events:» в логе, ротация не срабатывает (объём мал), 0 SEVERE/FATAL.
4. Инвариант: java diff = botai/** + GameServer ≤1; master-флаги False; run_all базлайн.

**Тест-план:** acceptance: `scripts/verify-events.sh`; unit: EventBusTest (run_all).

**Оценка:** BotEventBus/Type/Event ~150, журнальный подписчик ~80, источники в адаптере ~60, харнесс ~160, verify ~100.
