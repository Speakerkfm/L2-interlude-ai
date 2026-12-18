# Wi [PHASE-1.1] kernel-core
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «BehaviorKernel»
**Зависимости:** Фаза 0 (карта §2/§8, BotAiConfig, стенд)
**Цель:** шардированный тик-движок BehaviorKernel с изоляцией ошибок, стаггерингом, LOD и TickMonitor, тикающий hot-ботов живой популяции по флагу; при выключенном флаге — ноль изменений поведения сервера (одной фразой).

**Контекст (карта Фазы 0):** образец изолированного шедулера — `LivingPopulationLifecycle.schedule` (свой `ScheduledExecutorService`); реестр hot-ботов — `PhantomManager.livingPopulationPhantoms()` → `Map<Long, Player>`; перебор видимости — `World.forEachVisibleObjectInRange`; бут-строковый паттерн новых менеджеров — `GameServer.java:318` (`PhantomManager.getInstance()`); константы — `BotAiConfig` (SHARD_COUNT, L0/L1/L2 периоды, бюджеты, ATTENTION_RADIUS, MAX_CONSECUTIVE_FAILS). Тестовая конвенция — main()-харнессы `tests/java/` + списки в `tests/run_all.sh`.

**Дизайн-решения:**
- пакеты: `com.livingworlds.botai.kernel` (BehaviorKernel, BotTick, TickRoster) и `com.livingworlds.botai.observe` (TickMonitor);
- 8 шардов `ScheduledThreadPoolExecutor` (daemon, имена `BotAI-0..7`), аффинность `shard = botId % SHARD_COUNT`; стаггер `initialDelay = (botId % 40) * (period / 40)`; `scheduleAtFixedRate` на (bot, слой) с busy-skip (`AtomicBoolean` на бота — тик не перезапускается поверх незавершённого);
- per-bot try/catch → TickMonitor.failures(bot); `failures > MAX_CONSECUTIVE_FAILS` → suspend (снятие с расписания до переподключения);
- LOD: FULL если в ATTENTION_RADIUS есть живой игрок (не-фантом) или бот в бою (флаг из тика); при смене LOD — перепланирование с новым периодом (L0 250/500 мс); мгновенное повышение приоритета — событийно через ON_CREATURE_SEE не делаем в 1.1 (запись в ограничения, перекрытие ≤ одного периода IDLE);
- реестр: `TickRoster` синхронизируется diff-ом `livingPopulationPhantoms()` каждые 5 с (add/remove расписаний), собственный однопоточный таймер;
- тик-интерфейс `BotTick { void tick(Player bot, TickContext ctx) }` — в 1.1 единственная реализация `NoopTick` (метрики времени исполнения; боевая логика — Wi 1.2 подключит FSM как новую реализацию);
- `TickMonitor`: на слой — кольцевая выборка задержек (мкс) → p50/p95/max; счётчики overrun (превышение бюджета слоя) и failures; экспорт каждые 30 с в `dist/game/log/BotAi-ticks.txt` (паттерн LivingPopulationStateFiles, атомарная запись);
- включение: новый ключ `botAiEnabled` (BotAiConfig + BotAi.ini, **дефолт False** — сохраняет сток; ключ отсутствует в Прил. E, добавлен по решению владельца о флаге, журнал 2026-12-15); бутстрап: одна строка в `GameServer.java` рядом с `PhantomManager.getInstance()` — `BotAiBootstrap.init()` (лениво: при выключенном флаге не создаёт ни потоков, ни таймеров).

**Anti-scope:** никакой боевой логики/FSM (Wi 1.2), L1/L2 — только их периоды в конфиге; не меняем Phantom-циклы и livingpop; LLM/кланы — нет; ядро ядра Mobius не трогаем (кроме 1 строки GameServer).

**Критерии приёмки (проверяемые):**
1. Красные до: `tests/java/BehaviorKernelTest` (компиляция падает — классов нет), `scripts/verify-kernel.sh` (падает).
2. Харнесс зелёный после: шард-аффинность (бот всегда в потоке `BotAI-{id%8}`), стаггер (стартовые фазы разнесены), busy-skip (тик ≥2× периода не параллелится), изоляция (кидающий бот: шард жив, счётчик растёт, suspend после N), overrun фиксируется при синтетически долгом тике.
3. TickMonitorTest: p50/p95/max корректны на известной выборке; файл экспорта пишется атомарно.
4. Стенд: `botAiEnabled = False` → бут без потоков BotAI (jstack/лог), run_all на базлайне, инвариант «ноль изменений» (java/ diff = botai/** + 1 строка GameServer); `botAiEnabled = True` + профиль 100 hot-ботов (HandoffAllHot, патч с восстановлением как в soak) → 30 мин: p95 L0 ≤ 8 мс и p50 ≤ 3 мс по монитору, 0 SEVERE/FATAL, 0 suspended без причины.
5. Журнал: метрики прогона приложены.

**Тест-план:** acceptance: `scripts/verify-kernel.sh` (харнессы + стенд-режимы + инварианты); unit: BehaviorKernelTest, TickMonitorTest (main-конвенция, в run_all); soak: 30 мин в этом Wi (4 ч — Wi 1.8).

**Оценка:** ~450 строк Java (kernel+monitor+bootstrap) + ~250 строк харнессов. На границе §0.3; если ревью покажет — дроблю на 1.1a (kernel) / 1.1b (monitor) до согласования спеки.
