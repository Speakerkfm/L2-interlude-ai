# BotAi — инвентаризация фич, логика и мониторинг

Дата: 2026-12-22 (сверено после quality-кампании R1–R10b и M38–M42). Источник: код
`java/com/livingworlds/botai/` (**12 890 строк, 94 файла, 12 пакетов**),
TDD `l2-livingworlds-pvp-ai-bots-tdd.md`, журнал `agent-journal.md`, живой стенд
(500 ботов, сервер dev-stand). Статусы проверки: **live** — подтверждено на живом стенде
(события в логе), **test** — покрыто харнессом `tests/run_all.sh`, **code** — только чтение кода.
Гейты качества (PMD-рачет + регрессия) обязательны: `scripts/quality-check.sh`,
`tests/run_all.sh`, хуки `scripts/hooks/` (см. AGENTS.md).

---

## 1. Архитектура

```mermaid
flowchart TD
    subgraph Kernel["Ядро (kernel/)"]
        BK[BehaviorKernel — шардированный тик-движок] -->|500мс FULL / 2с IDLE| AD[LivingBotAdapter ×500]
        TR[TickRoster — sync ростера] --> BK
        BS[BotAiBootstrap — весь wiring + периодика 60с]
    end
    AD -->|CombatStimulus| L0
    AD -->|TargetFacts| L1
    AD --> L2
    L2[L2 mind/: GOAP-цели] -->|driveGoal| AD
    L1[L1 layers/: legality + utility-скоринг] -->|intended target| AD
    L0[L0 layers/: боевый FSM] -->|CombatAction| AD
    AD -->|события| EB[BotEventBus] --> JRNL[journals: events/combat jsonl]
    BS --> L3[L3 social/: совет клана, LLM] --> DB[(MySQL)]
    BS --> L4[L4 director/: WorldDirector, охоты, гео] --> DB
    BS --> EXP[TickMonitor → BotAi-ticks.txt]
    GD[gen-dashboard.py --json --watch] -->|читает journals+DB| DASH[BotAi-dashboard.json → l2admin]
```

Принципы:
- **Game-free ядра**: все классы в `layers/mind/social/director` — чистые решения без движка;
  исполнение (движение, зелья, касты, телепорты) — в адаптере (`kernel/LivingBotAdapter`;
  R1 2026-12-22 вынесен из `BotAiBootstrap` в свой файл — логика не менялась).
  Отсюда: **ни один класс вне `kernel/` не пишет логов** — весь мониторинг через адаптер.
- **Асинхронность LLM** (§5.3): тик уходит дальше, ответ приходит позже.
- **Детерминизм вместо рандома**: splitmix-хэши (Discipline, EngageJitter, AmbushRoll.coin,
  FactionAxis, PkPlan) — одно и то же решение в одном окне, воспроизводимость.
- **Периодика живёт в одном 60-сек свипе** (`BotAiBootstrap.periodicSweep`, R8 2026-12-22
  вынесен из лямбды init) с `catch Throwable` на каждый блок — падение одного блока не
  убивает цикл (урок 48h-soak: OOME убил `scheduleWithFixedDelay` навсегда).
- **Statics остаются statics** (оценка R9 2026-12-22): `BotAiBootstrap` — осознанный
  single-JVM синглтон в стиле L2J (как `World`/`GameServer`): поля инициализируются
  один раз в `synchronized init()`, жизненный цикл = жизнь сервера. Перевод в instance-сервисы
  дал бы чисто косметический DI без изменения поведения, но потребовал бы растворить
  R1-мостик `import static BotAiBootstrap.*` у четырёх kernel-классов и протащить
  контекст через `TickRoster`/адаптер/`GeoHealerPass` — churn против замороженного
  лог-контракта. `MutableStaticState` исключён из PMD-ruleset именно поэтому (S1);
  решение пересматривается, если появится второй инстанс BotAi в одном JVM (его нет
  в планах).

---

## 2. Сводная таблица фич

| Фича | Слой | Файлы | Веха | Проверка |
|---|---|---|---|---|
| Тик-движок (шарды, LOD, изоляция) | ядро | kernel/BehaviorKernel | Wi 1.1 | test+live |
| Боевой FSM | **L0** | layers/L0CombatFsm | Wi 1.2 | test (selftest) |
| Сигнал отхода + безопасная точка | L0 | RetreatSignal, SafePoint | Wi 1.2 | test |
| Легальность цели (§4.3) | **L1** | HostilityVerdict | Wi 1.3 | test |
| Utility-скоринг цели | L1 | L1TargetScoring, TargetFacts | Wi 1.3 | test |
| Фокус-протокол партии | L1 | FocusBus | Wi 1.4 | test+live |
| Дисциплина/джиттер (анти-«идеальный бот») | L1 | Discipline, EngageJitter | Wi 1.2/§12 | test |
| Погоня + цепочки капов | L1 | Pursuit + LivingBotAdapter M28/M30/M31/M41 | Wi 1.6, M28-31 | live |
| GOAP-lite выбор цели жизни | **L2** | GoapLite, GoalFacts, Goal | Wi 2.6 | test |
| Выбор фарма-спота | L2 | SpotPicker, Anchor | Wi 2.6 | test+live |
| Засада (§9.7) | L2 | AmbushRoll | Wi 2.5 | test+live |
| PK-патруль (§9.6) | L2 | PkPlan + wiring | Wi 4.4 | test+live |
| Карма-политика (§8.6) | L2 | KarmaPolicy | Wi 2.4 | test |
| Анти-кемп жертв | L2 | VictimCamp | 2026-12-18 | live |
| Черты личности → пороги | L2 | TraitTuning + BotProfile | Wi 2.2 | test |
| Обиды (§6.2) | **L3** | GrudgeService + DAO | Wi 2.3 | test+live |
| Совет клана (LLM) | L3 | ClanCouncil + 5 файлов | Wi 3.3 | live |
| Guardrails + fallback | L3 | Guardrails, FallbackPolicy | Wi 3.3 | test |
| Наёмники (§8.5) | L3 | MercService, MercCommand | Wi 4.7 | live |
| Захват спотов + ультиматумы | L3 | SpotClaims | Wi 4.1 | live |
| Fight-or-withdraw | L3 | ContestUtility | Wi 4.1 | test |
| Наказание слабых ультиматумов | L3 | ContestPunish | M33/M34 | live |
| Ось Ketra/Varka | L3 | FactionAxis | Wi 4.6 | test |
| Гербы кланов | L3 | ClanCrests | M31 | live |
| WorldDirector анти-снежок | **L4** | WorldDirector, WorldMetrics | Wi 5.1 | live |
| Окна активности (§9.5) | L4 | ActivityWindows | Wi 4.8 | live |
| Cold→hot триггеры (7 шт) | L4 | HotTriggers | Wi 5.8 | live |
| Масс-битвы (§12.5) | L4 | MassPlan | Wi 4.5 | live |
| Реестр присутствия (§9.8.1) | L4 | PresenceRegistry | Wi 2.7 | live |
| Охоты на РБ (§9.2) | L4 | director/RbHuntLedger + ядро | Wi 4.2, M5-M37 | live |
| Эпик-раши | L4 | RbHuntLedger (epic) + ядро | Wi 4.3 | live |
| Самообучающаяся геодата | L4 | GeoHealer/Learned/Router | Wi 4.10/5.6 | live |
| Экономика войны (§11) | L4 | EconomyFlow + econ tick | Wi 5.3 | live |
| Убийца (karma→rampage) | сквозная | LivingBotAdapter | M35a/b/c, M41 | live |
| Zerg-evasion | сквозная | LivingBotAdapter | M36 | live |
| LLM-шлюз | инфра | llm/ | Wi 3.1 | live |
| Keep-warm ростера | инфра | Bootstrap | Wi 2.9b | live |
| Персистентность | инфра | persistence/ | Wi 2.1 | live |
| Дашборд + behavior-аналитика | инфра | gen-dashboard.py | Wi 5.4/5.7 | live |

---

## 3. L0 — боевой FSM (`layers/L0CombatFsm`)

**Логика.** Чистая функция переходов `next(state, stimulus)` + per-bot карта состояний
(`step()` считает и хранит, `forget()` при detach). Порядок правил — первое совпавшее выигрывает:

1. `dead` → DEAD.
2. DEAD+ожил → RESPAWN_RUN → (hostile → ENGAGE | safe point → PATROL | держится).
3. **Отход приоритетнее боя** (кроме REGROUP): `retreatSignal || state==RETREAT ||
   (hostile && hpPct ≤ retreatHpPct)`. retreatHpPct — персональный (Wi 2.2, агрессия).
   В безопасной точке → REGROUP (липкий). Отход намеренно липкий до точки — анти-осцилляция.
4. REGROUP держится до `partyAliveCount ≥ 6`.
5. Кайт-гистерезис лучника: ≥600 → ENGAGE, <300 → KITE.
6. Хилер: party lowest hp ≤30% → HEAL_ALLY, держится до <70% (полоса гистерезиса 30↔70).
7. Вход в бой: лучник <300 → KITE; есть фокус → FOCUS_FIRE; иначе ENGAGE.
8. Бой без hostile → PATROL; город: shopDue → SHOP → TOWN → PATROL.
- Зелья добавляются только в боевых состояниях: HP ≤40%, MP ≤25%.

14 состояний (`CombatState`); ASSIST/SUPPORT/TOWN/SHOP — стабы.

**Ключевые особенности.**
- Адаптер гасит «мирные» состояния: IDLE/PATROL = «PvP-стимула нет, бот принадлежит
  PvE-драйверам движка» (решение владельца: оверлей-флаг).
- `CombatStimulus` без клампов намеренно — кривые значения не должны крашить FSM.

**Мониторинг сейчас.**
- Лог `BotAi FSM bot=… A -> B` — только в `ASSIST_SELF_TEST`-режиме.
- `BotAi events:` минутная строка содержит KILL/DEATH/RETREAT/REGROUP/POTION/… (счётчики).
- `log/BotAi-ticks.txt`: `L0 count/p50/p95/max/overruns` (TickMonitor) → дашборд p95.
- Событийный журнал `BotAi-events.jsonl` (RETREAT, REGROUP, POTION…).

**Реализовано (M39/M40).** Гистограмма состояний (`BotAi states:`, бары на Features),
осцилляции (`osc=`), причины отхода (`BotAi retreat: hp/leader/outnumbered` — эпизоды
по rising edge; M40: 2.0×преимущество, в счёт идут только враги в 900 юнитах).
**Потенциально добавить.** Распределение по парам переходов (какие A→B доминируют
в osc) — сейчас осцилляции без разбивки.

**Корректность.** Харнесы Wi 1.2 + selftest-скрипты (6 сценариев через реальные переходы).
Риск: карта состояний FSM растёт без `forget()` при detach — в адаптере detach есть;
per-bot память ограничена числом ботов. Липкий RETREAT проверен живьём (боты доходит
до safe point даже с полным HP — анти-пинг-понг, так задумано).

---

## 4. L1 — выбор цели (`layers/`)

### 4.1 Легальность: `HostilityVerdict.classify`
Приоритет: AMBUSH → GRUDGE (обида>0) → CLAN_WAR → SPOT_CONTEST → FLAGGED_PK
(pvpFlag>0 || karma>0) → NONE. `grudgeBoost = clamp(grudgeSum,0,5)` едет с каждым вердиктом.
`HostilityReason.MURDER` — флаг rampage M35 (ставится в адаптере, не в classify).
PK_HUNT и FACTION_ENEMY — зарезервированы, классификатор их не производит.

### 4.2 Скоринг: `L1TargetScoring`
- Фильтр: hostility≠NONE, level ≥ MIN_PVP_LEVEL=20, dist ≤ ATTENTION_RADIUS=2500.
- `threat = 0.5·level + 0.3·gearTier + 0.2·classWeight`.
- `score = 1.0·threat + 2.0·focus + 0.8·(1−dist/radius) + 0.6·(1−hp/100) + 0.5·grudge + 1.5·called`.
- Тай-брейк по меньшему targetId — детерминизм между шардами.
- Цель пересканируется раз в L1_PERIOD_MS (не каждый тик L0).

### 4.3 Фокус-протокол: `FocusBus`
Публикация фокуса партии (TTL, паблиш обновляет), claim-слоты §12.4 против оверкилла:
на цель — лимит претендентов (по размеру партии), излишек уходит на следующую цель по скорингу.

### 4.4 Дисциплина и джиттер
- `Discipline.follows(botId, bucket, p)`: splitmix от (botId,bucket) → подчинение приказу
  с вероятностью p (дефолт 0.9). Один (bot,bucket) — одно решение.
- `EngageJitter.ms(botId)`: пре-атаковая задержка 200–800 мс, стабильная на бота.
  Оба — анти-«идеальная синхронность» (§12.2/§12.4).

### 4.5 Погоня: `Pursuit` + цепочки (M28/M30/M31)
- Чистое ядро: видим → CONTINUE; elapsed > PURSUIT_MAX_SEC (6–16 по riskTolerance) → BREAK.
- **M28**: после break-off кулдаун acquisition — FSM обязан упасть в PATROL, цель-слой
  получает ход (Ithor: 13 погонь подряд, 0 фарма за 9 мин).
- **M30**: мерцание видимости освежает per-sighting кап → цепочка получает **жёсткий общий
  бюджет** `PURSUIT_CHAIN_MAX_MS=45с` + `PURSUIT_COOLDOWN_MS=12с` (Quoran: 49 погонь, 0 фарма).
- **M31**: убийца неутомим — при rampage капы/кулдауны отключены (`Verdict.CONTINUE` форсом).

**Мониторинг L1 сейчас.**
- `BotAi pursue: bot=… broke off (chain cap 45s, cooldown 12s)` / `(pursuitMaxSec=…)` —
  единственный лог погонь, оба формата в адаптере.
- `BotAi assist: share=X/Y` раз в минуту — доля атак по фокусу (Wi 1.4 KPI).
- `BotAi events:` PURSUE_START/PURSUE_BREAK, TARGET_SWITCH, FOCUS_CHANGE.
- `BotAi attack: bot=…` / `BotAi disengage:` — вход/выход из боя.
- `BotAi kill: bot=… slew player=… victimFlag/victimKarma/killerKarma…` — полный контекст килла.

**Реализовано (M39).** `focusDenied` в строке `goals:`, распределение HostilityReason
выбранных целей (`BotAi hostility:`), топ рецидивистов chain-cap на Features.
**Потенциально добавить.** Средний скоринговый зазор best/second — монотонность выбора.

**Корректность.** Логика фильтра/скоринга покрыта `L1ScoringTest`, легальность —
`HostilityClassifierTest`, фокус — `FocusBusTest`, дисциплина — `DisciplineTest`.
Капы M30/M31 верифицированы живьём (срезы 25 ботов до/после фикса).
Риски (code): FocusBus — карты `_claimsByParty`/`_focusByParty` мёртвых партий чистятся
только лениво; гонка check-then-add может пропустить лимит на такт (безопасно).

---

## 5. L2 — цели жизни (`mind/`)

### 5.1 GOAP-lite (`GoapLite.pickGoal`, строгое старшинство)
1. фактов нет → FARM_SPOT;
2. **AMBUSH**: aggression ≥ порога + легальная цель рядом + HP ≥50 (захардкожено);
3. **AVENGE**: grudgeSeverity ≥ AVENGE_GRUDGE_MIN && revengeDeclared;
4. **TRADE**: inventoryPct ≥ порога;
5. **GEAR_UP**: gearScore низкий || дефицит адены;
6. default FARM_SPOT. Переоценка раз в GOAL_REEVAL_SEC.
CONTEST_SPOT/EPIC_RUSH/RAID_BOSS из enum недостижимы из pickGoal — охоты/ультиматумы
ведутся параллельными механизмами (RbPlan/SpotClaims), а не через goal-слой.

### 5.2 Выбор спота (`SpotPicker`)
`score = weight − load·SPOT_COMPETITION_WEIGHT − (dist/10000)·SPOT_DISTANCE_WEIGHT`
(M26a: дистанция — реальная цена). Гейт уровня [+3 перелёт]. Тай-брейк: ближе → меньше имя.
D5 (в адаптере): персональные баны якорей с TTL 60с (анти-пинг-понг Ashel: 104
fail-repick/3 мин), fail-repick кулдаун, шторм 3-х застреваний за 10 мин → прямой arrival.
R3 2026-12-22: состояние перехода к якорю — в `mind/AnchorTravel` (страйки, гейт
у якоря, окно repick), марш охот — в `mind/HuntMarch` (орбита M25, страйки M10,
GK-вердикт, cadence M21/M22a); оба — game-free стейт-машины с харнессами.

### 5.3 Засада (`AmbushRoll`, §9.7)
Гейты: уровень ≥20, tierGap ≤ BAND_PROXIMITY_AMBUSH. Эффективная агрессия:
`aggr + advantage·0.06 + (risk−0.5)·0.10 + freshGrudge·0.08` ≥ 0.70; монетка —
splitmix по (окно, salt) < `0.15 + 0.85·headroom`. Детерминизм внутри минуты +
latch против републикации (урок: 1.08M публикаций, 60% журнала за 5ч).

### 5.4 PK-патруль (`PkPlan` + wiring, Wi 4.4)
Патрулирует только там, где `occupancy ≥ 1` (чужие есть), ставка rate/hour через
splitmix-монету по (party, минута), окна PK_HUNT_WINDOW_MIN с кулдауном партии.
Victim-гейт: мирная зона нет, victim ≥20, |Δlevel| ≤ 20. `victimPartySize` не используется
(задел §10.4). Лог: `BotAi pk-patrol: bot=… hunts X for N min` / `returns to farming`.

### 5.5 Карма-политика (`KarmaPolicy`)
NORMAL / FARM_PASSIVE (красный в поле) / AVOID_CIVILIZATION (красный у города/гардов);
underAttack → NORMAL всегда — красный легальная цель, самозащита без иммунитета.

### 5.6 Анти-кемп (`VictimCamp` + `AnchorCluster`, M43/M44)
N смертей (дефолт 3) за окно 30 мин **по кластеру якорей** (радиус
`pvpVictimClusterRadius=4000`, идентичность = минимальное имя в кластере) — любой
убийца (закрывает эксплойт «86 кредитов, 86 разных убийц, одна жертва»; срез #7:
15 смертей Halidil, размазанных по башням cruma, не набирали порог ни на одном
якоре). Смерти копятся по radius-кластеру; **выход** (миграция и выселение с
benched якоря) исключает весь **регион** — `regionOf` срезает хвостовой номер
(`cruma-tower-8` → `cruma-tower`), `leaving()` = radius-кластер ∪ одноимённый
регион. M44-мотив: цепочка cruma длиннее любого разумного радиуса, при
кластерном исключении все выселения перепикивали соседнюю/дальнюю башню того же
пояса (392/392 intra-cruma, 92% киллов мира — cruma); после M44 intra-region
выселений 0, потоки уходят в forest-of-mirrors / partisan-hideaway / ant-nest.
Строгая лестница сохранена: нет якоря вне региона по уровню — бот стоит.
Лог: `BotAi anti-camp: bot=… migrates off X (+N anchor cluster, 3 deaths in 30min)`.

### 5.7 Черты → пороги (`TraitTuning`)
lerp по профилю: retreatHpPct 15–55 (aggr), pursuitMaxSec 6–16 (risk), orderProbability
0.5–1.0 (discipline), orderDelay 200–1200мс (loyalty, выше=быстрее), lootRadius 400–1200
(greed), chatThreshold 0.2–0.95 (chattiness). Нет профиля → глобальные дефолты
(orderDelay → 0, chat → никогда).

**Мониторинг L2 сейчас.**
- `BotAi goal: bot=… travels to X (Y units)` / смена цели — GOAL_CHANGE в events.jsonl.
- `BotAi zone: bot=… anchor=X dist=Y` — факт присутствия (§9.8).
- `BotAi ambush:` — синтетика selftest; реальные засады: AMBUSH_STARTED в events.jsonl
  + SKIRMISH/AMBUSH в war_event (KPI incidents24).
- `BotAi pk-patrol:`, `BotAi anti-camp:`.
- Дашборд behavior: goal churn (GOAL_CHANGE/бот), top1 зона, zerg-share киллов.

**Реализовано (M39/M42).** Гистограмма Goal (`BotAi goals:`), воронка засады
в эпизодах (`ambushRolls`/`ambushFired` = бот-минуты; M42: раньше считали тики —
2.3M «срабатываний» за 20 мин), топ-8 occupancy якорей на Features.
**Потенциально добавить.** Причина смены спота (конкуренция/дистанция/бан) — в логе факт.

**Корректность.** `GoapLite`/`SpotPicker`/`AmbushRoll`/`PkPlan`/`KarmaPolicy`/`VictimCamp`
— харнессы зелёные. Риски (code): AmbushRoll cooldown в «окнах», а не мс — контракт
вызывающего; GrudgeService глотает ошибки DAO молча.

---

## 6. L3 — социальный слой (`social/` + `mind/` частично)

### 6.1 Обиды (`GrudgeService`, Wi 2.3)
DEATH-событие → severity = 1 (2 при groupKill) + 2 если киллер красный + faction-буст
(Ketra/Varka зона). Кэш на жертву TTL 60с; дедлайн-распад читается на стороне DAO.
Питает: GoalFacts.grudgeSeverity (AVENGE), HostilityVerdict (легальность+буст), FallbackPolicy.

### 6.2 Совет клана (`ClanCouncil`, Wi 3.3)
Пайплайн: CouncilLedger (каденция: WAR_REVIEW и т.д., лимит COUNCIL_MAX_PER_DAY, badStreak≥2
→ форс-fallback) → ClanBrief (persona + worldBrief в токен-бюджете) → LlmGateway (async) →
CouncilDecision.parse (ленIENT-парсер, не JSON) → Guardrails (вето) → executor. Любой сбой →
FallbackPolicy (детерминистский: peace при аттриции → revenge по обиде → recruit → hold).
Аудит каждого решения в `council_decision` (verdict/confidence/rationale/reject_reason).

### 6.3 Guardrails (§7.4)
Меню (9 действий) → confidence ≥0.5 → пре-условия: war_declare требует members ≥
MIN_WAR_MEMBERS, клан ≥3 уровня, нет войны, казна ≥ WAR_RESERVE. Вето ≠ fallback:
вето — ничего не делаем.

### 6.4 Наёмники (`MercService`, Wi 4.7)
Контракт: reward = share казны (≥ MERC_REWARD_MIN), TTL 60 мин. Вступление по
`botmerc join`, лимит/день/игрок. Сеттл: каждому участнику reward из казны (казна
осушается до нуля, лишним молча не платят).

### 6.5 Споты (`SpotClaims` + `ContestUtility` + `ContestPunish`)
- Claim с TTL (SPOT_CLAIM_MINUTES); чужая живая claim не перезаписывается.
- Contest: density чужих ≥ SPOT_CONTEST_DENSITY → ультиматум (1 на пару партий за
  кулдаун). Fight-or-withdraw: `strengthRatio·temper·cohesion + hate ≥ base`,
 Floor 0.15 → всегда WITHDRAW.
- **ContestPunish** (M33/M34): слабый ультиматум (ratio ≤ max) с вероятностью prob →
  карательный хант на держателя/локацию; аборт после CONTEST_PURGE_ABORT_SEC=300с без
  килла, кулдаун цели 600с (закрыл петлю Uldil 15-мин dogpile); килл закрывает все ханты
  на жертву. Withdraw-стрим: 3 отхода за 10 мин → якорь в бенче, демандеры разводятся.

### 6.6 Ось Ketra/Varka (`FactionAxis`, Wi 4.6)
Клан → фаза по splitmix(clanId), стабильная без хранения. Враждебность только в
зонах «ketra*»/«varka*» (Годдард), грамп-буст обид в зоне.

**Мониторинг L3 сейчас.**
- `BotAi council: WAR_REVIEW clan=…` / `council: sense pass` / `no council stack`.
- Таблица `council_decision` (дашборд: последние 15 с verdict/reject_reason).
- `BotAi punish: holder party=… opens a purge hunt on X — first target bot=… (ratio=…)`.
- `BotAi ultimatum: bot=…`, `BotAi withdraw-divert: bot=…`.
- `BotAi merc: contract #…`, `BotAi merc: clan …` + в игре `[Наёмники] …`.
- KPI дашборда: wars (активные), grudges (открытые), chests (сумма казн), grudgeTop.
- `BotAi llm: provider unreachable (…)` / `token budget over 80%` / degraded-строки.

**Реализовано (M39).** Воронка совета (applied/fallback/rejected из council_decision
на Features), латентность LLM (`llm_call_log.duration_ms`, p50/p95 на Features).
**Потенциально добавить.** Спор-статистика ультиматумов (открыто → fight/withdraw →
punish → kill), сеттл-аудит наёмников (paid/отказано), причина вето Guardrails топ-N.

**Корректность.** Council-цикл живой (записи в council_decision есть, fallback-режим при
429 от шлюза наблюдался 20-22 дек). Риски (code): CouncilLedger `lastCallMs` один на все
decision-points (любой вызов блокирует все точки на кулдаун); MercService `_joinsToday`
растёт вечно; ContestPunish — глобальные статик-карты без чистки мёртвых партий;
FactionAxis привязан к префиксам имён якорей (сломается при переименовании).

---

## 7. L4 — директор мира (`director/`)

### 7.1 WorldDirector + WorldMetrics (Wi 5.1 + M38)
Снежок: gini(clanPower) > giniAlert → THREAT_BRIEF всем средним против топа + HOT_SPOT
слабейшему (один слот события). Спокойствие: дефицит mass-битв → DOUBLE_WAR; низкий
encounterRate → RUMOR. M0 (денежная масса) и gini пишутся в `BotAi-director.jsonl`.
KPI killShareAlert — только алерт, никогда автолимит (§10.4, решение владельца).
**M38 (правда о мире)**: `incidents` = реальные bot-vs-bot киллы последнего часа
(деки с пруном), а не vendetta-only SKIRMISH из war_event (раньше 42 реальных килла
за 15 мин считались как inc/h=0 → KPI_TOPUP голодал вечно и будил холодных ботов в
мясорубку); `clanPower` — по `Player.getClanId()` реальных кланов (была стендовая
карта: gini=0.00 при 27 кланах). Верифицировано: inc/h 26→50, KPI_TOPUP 91/15мин→0,
geo-demote 266/15мин→0.

### 7.2 Окна активности (Wi 4.8)
PRIME (mass-битвы разрешены только здесь), NIGHT (sleepShare ботов, lower-band density
×0.5), DAY. Лог: `BotAi windows: hour=… cls=… sleep=…` каждый цикл + блокировки
`windows: mass events blocked`.

### 7.3 Cold→hot триггеры (Wi 5.8, 7 из 17)
Приоритет WAR_RESERVE > AVENGE > RAID_CALL > KPI_TOPUP > ECONOMY > ZONE > TIER;
бюджет пробуждений за цикл, пер-бот кулдаун 10 мин. Факты: KPI_TOPUP по снапшоту
директора (M38: по реальным киллам), WAR_RESERVE по масс-вызову, остальные — ядра
доказаны юнитом, факты в проде. **M38**: hot-wake не будит холодных ботов, чей якорь —
мясорубка (≥6 киллов/10 мин, `hotWakeGrinderKills`). Лог: `BotAi hot: reason=…`
(Counts по типам — Features, M39).

### 7.4 Масс-битвы (Wi 4.5)
shouldCall (война + ≥2 партий с обеих сторон + парный кулдаун 240 мин) → rally по
присутствию (score = min·10 + сумма) → сборка ≤15 мин в радиусе → winner по потерям.
Лог: `BotAi mass: battle START/OVER`, `mass: party=…`, war_event MASS_BATTLE (KPI mass24).

### 7.5 Реестр присутствия (Wi 2.7)
Event-sourced: enter/leave/heartbeat по якорям. **Честность**: снапшот отстаёт на
INTEL_DELAY (разведка не мгновенна), TTL выпавших партий. Трим событий каждые 1024
аппенда (урок 48h-soak). Питает SpotPicker (load), MassPlan (rally), PresenceRegistry
лог: `BotAi presence: anchors=N busy2+=M` каждый цикл.

### 7.6 Охоты на РБ (Wi 4.2/4.3 + M5-M37)
**M45 (живое наблюдение у Zyrnna)**: (а) `attackBoss` повторно выдаёт
`Intention.ATTACK` каждый кадр — `doCast` M27 останавливал автоатаку, а guard
«цель уже босс» никогда её не возобновлял: боты кастовали раз в 3с и не били
обычной атакой; (б) curse-гейт в `pickParties`: сток-проклятие бьёт любого
выше босса на 8+ уровней (`Creature.java`) — гейтится **максимум уровня
членов** партии (`PartyRef.maxMemberLevel`; раньше в `PartyRef` попадал
случайный первый бот), 7-арг совместимый конструктор сохраняет старые вызовы.
**R2 2026-12-22**: lifecycle-состояние (охоты/бенчи/кулдауны/engage/rejoin-backoff)
и решения — в `director/RbHuntLedger`, юнит-пин `RbHuntLedgerTest` (кейсы M5/M9/M33/M37/F2);
ядро (`BotAiBootstrap` хелперы + `huntFor` адаптера) собирает факты и применяет эффекты,
форматы логов не менялись.
Конвейер (тик 60с): сбор живых целей (RB 20–76 из RaidBossSpawnManager + GrandBoss'ы,
кроме EPIC_UNREACHABLE) → фильтры: benched (вайп → 1ч бенч; M37-истечение → 10мин/1ч),
M36 zerg-blocked (≥5 чужих партий в 4к → пропуск окна), кулдаун партии 90 мин,
holder-skip (M33) → pickParties (idle, ±7 уровней, ≥3 членов, value=dist−members·2000,
cap 2 на босса) → марш (live-refresh координат, GK-jumps, M10 watchdog, M21 full-leg,
M25 орбита-детектор, M13 re-join со снапшота, M33 verify+бэкофф x3/5мин) →
финал-стейт-машина `finish` (CREDIT_KILL / CLOSE_NO_CREDIT / WIPE_BENCH / DROP_ORPHAN
+ миграции) **+ M37 deadlineEnd** (idle >30 мин без контакта / engaged >60 мин общей
жизни → EXPIRE_IDLE/EXPIRE_STALE, бенч босса, кулдаун партии).

История багов конвейера (все закрыты, live-верифицированы): D4 (движок не кастует на
РБ → свой каст-каденс), F1 (RETREAT/DEAD не рушат марш), F2 (роспуск партии → тихий
дроп), M5 (снапшот членов + миграция на выжившую партию), M13 (errand-планировщик
выдёргивает членов), M19 (пин hot на марш), M25 (орбита вокруг препятствия), M26/M36
(zerg-перемалывание), M33 (phantom re-joins, holders), M34 (аборт карательных), **M46 (411 wasted
Might of Heaven на Carnamakos race=CONSTRUCT — нежить-нуки жгли 3с-GCD в ноль
против чужих рас, 19 боёв/0 киллов; выбор скила теперь через движковые ворота
`Skill.checkCondition`. Живая верификация: MoH на constructs = 0, на нежить
кастуется законно)**,
**M37 (зомби-охоты занимали все 8 слотов MAX_CONCURRENT навсегда — конвейер умирал
до рестарта; после фикса первый EXPIRE_IDLE сработал живьём ровно по дедлайну:
12:10:45 «never reached epic-29001 within 30min», слот освобождён, конвейер продолжил
назначения)**.

### 7.7 Самообучающаяся геодата (Wi 4.10 + 5.6)
Loop: GeoHealer.observe (клетка 512×512, застревание = нет |dx|+|dy|>minDelta за окно)
→ эскалация NUDGE → TELEPORT_SAFE (≥3 страйков, только с geoHealerTeleport) → DEMOTE
(≥8; дёмоут = cold-переход движка, бенч keep-warm) → GeoLearned (рёбра якорей:
p50/проходимость/blocked при fails≥N && failRate≥0.5; страйк-клетки; escape-векторы;
EMA дрейфа якоря по прибытиям) → GeoRouter (BFS по **доказанным** рёбрам, нет пути →
GK-jump). Сохранение каждые 5 мин, expireBlocked TTL 30 мин.
Лог: `BotAi geo: seen/fixed/queued`, `geo: nudge/teleported/demote/escape/learned store`.

### 7.8 Экономика войны (Wi 5.3)
farmShare (жадность → доля в казну), компенсации за смерть (level-надбавка), m0,
canCompensate (казна платит только выше war reserve). Лог: `BotAi econ: clan …`.

**Мониторинг L4 сейчас.**
- Охоты: `rb-hunt assigned/re-joins/thinned/dissolved/closed/wiped/expired`,
  `rb-engage`, `rb-kill`, `epic-*`, `hunt-pin`, `rb-contest`; war_event RAID_BOSS/EPIC
  (дашборд bossHunts, liveBoss по combat.jsonl за 3 мин).
- Директор: `BotAi director: gini=… action …`, director.jsonl (m0/wars/gini series),
  behavior.gini/adena-джини дашборда.
- Гео: `BotAi geo:` — весь лайфцикл + дашборд behavior (edges/proven/top-edges).
- Windows/hot/mass/presence — выше.
- Экономика: `econ:`, KPI chests, behavior.egini.

**Реализовано (M39).** Воронка охот (`BotAi hunts:` active/max + assigned→…→migrated,
карточки L4 на Features), marchAvgMin, hot-триггеры по типам, assembly p50 масс-битв.
**Потенциально добавить.** Длительность snowball-режимов (циклов подряд gini>alert),
доля GK-jump против пройденных рёбер, потери сторон масс-битв.

**Корректность.** Охоты — самая выверенная подсистема (M5-M37, каждый фикс
live-верифицирован окнами наблюдения; M37: 13 назначений/5 закрытий/8 зомби → после
фикса конвейер жив 30+ мин с назначениями). Риски (code): WorldDirector `_eventActive`
залипает без `eventFinished()`; HotTriggers `_lastHotMs` не прунится; GeoLearned
`_arrivals` растёт бесконечно (EMA дрейфует к старым), save/load молча глотает IO;
GeoRouter O(A²)-BFS (масштаб якорей мал — ок); PresenceRegistry `_lastAnchorByParty`
без TTL.

---

## 8. Сквозные механики ядра (BotAiBootstrap + LivingBotAdapter)

### 8.1 Убийца (M35a/b/c + M41) — live
karma > 0 (движковый вердикт PK, опрос каждый тик — M35b) → ASCENDS: единственная цель —
зачистка локации от чужих (своя партия пощажена), MURDER бьёт марш-защиты/zerg-evasion/
амбуш-экономику. Смерть → FELL: karma=0 + storeMe() немедленно (M35c).
**M41 (circuit breaker)**: эпизод кармы живёт в статической карте (переживает churn
адаптера — раньше keep-warm пере-объявлял тот же rampage 42 раза за бут); 0 жертв за
`murdererLapseMin=10` → rampage гаснет в отшельничество (обычная ротация/легальность/
zerg-evasion возвращаются, карма чистится только смертью); килл мгновенно ре-армит;
одна погоня ≤ `murdererPursuitMaxSec=90` (безостановочный ≠ бесконечный). Живьём:
13 одновременных 0-жертвовых марафонов → после фикса FELL «(lapsed hermit)», ASCENDS
без спама.
Лог: `BotAi murderer: bot=… ASCENDS/claims/FELL …`. Дашборд: пилюля MURDERER в карточке
бота + перцентили life/victims на Features (M39).

### 8.2 Zerg-evasion (M36-часть + M41) — live
Соло-бот при ≥ PVP_SOLO_PRESSURE_PARTIES чужих партий в радиусе держит огонь
(`holds fire (N parties in radius)`); активный убийца — исключение, lapsed-отшельник
чувствует страх снова (M41). Потенциально: сколько ботов в эвасии сейчас (агрегат).

### 8.3 Keep-warm ростера (Wi 2.9b) — live
Композиция: cool новорожденных < KEEP_WARM_MIN_LEVEL, re-hot ≤25 остывших (Seed%:
приоритет, level ≥17, hunting), бенч дёмоутнутых гео (GEO_DEMOTE_BENCH_MIN). Ростер
держится ~500. Лог: `keep-warm: cooled/re-hot … roster=N`. **Потенциально**: churn
(re-hot/час) — индикатор стабильности композиции.

### 8.4 LLM-шлюз (Wi 3.1) — live
Единственный сетевой путь; бюджет токенов до сети (degraded не ходит в сеть), кэш
(TTL+cap), llm_call_log (ok/cache_hit/degraded/tokens). Логи: `llm: gateway ready/
provider unreachable/token budget…`. **Потенциально**: латентность вызовов, retry
политику нет (429 просто деградирует) — счётчик 429 по источникам.

### 8.5 Персистентность (Wi 2.1)
DAO: profiles, grudges, relations, council_decision, llm_call_log, war_chest, war_event.
Профили недоступны → мир живёт без персистентности (`profiles unavailable` warning).

---

## 9. Инвентарь мониторинга (сводка)

### 9.1 Логи (префиксы `BotAi …`, все — из kernel/: BotAiBootstrap + LivingBotAdapter)
`attack, anti-camp, ambush, anchors, assist, clan sense, council, director, disengage,
econ, events:, FSM, geo (seen/nudge/teleported/demote/escape/learned/healer/bench),
goal, hunt-pin, hot, keep-warm, kill, llm, mass, merc, murderer, periodic, presence,
profiles, pursue, punish, rb-hunt, rb-engage, rb-kill, rb-contest, roster, selftest,
stand, travel, ultimatum, windows, withdraw-divert, zone, zerg-evasion` — ~80 форматов.

### 9.4 M49: hp-aware усталость боя (press-the-wounded)

Wi 2.9c watchdog обрезал любой незавершённый бой на 45с; в безвоенную эпоху это
ровно до летального окна: 2006 stalemate-disengage за 6ч, 0 PvP-киллов,
SUM(pvpkills) заморожен при 7000 живых pvp-кастов. `layers/FightFatigue`:
пока hp цели < 35% и своё hp > 50%, бой тянется до 90с (FIGHT_PRESS_MAX_MS);
здоровая/отхилившаяся цель и раненый агрессор устают на старом капе.
Харнесс `FightFatigueTest` (границы: пороги строгие, hp≈0 — окно добивания).
Ручки: `fightPressMaxSec`, `pressTargetHpPct`, `pressSelfHpPct` (BotAi.ini);
эпизод-лог «BotAi press:» один раз за бой. Код-долг оплачен: `loadFightKnobs`
(NcssCount 302→301).

### 9.2 Метрики
| Источник | Что | Куда |
|---|---|---|
| `BotAi events:` (60с) | счётчики по BotEventType | лог |
| `BotAi assist: share=` | фокус-доля | лог |
| `BotAi presence: anchors=` | занятость якорей | лог |
| `BotAi-ticks.txt` | L0 p50/p95/max/overruns | файл → дашборд p95 |
| `BotAi-events.jsonl` | журнал событий (ротация) | behavior-аналитика |
| `BotAi-combat.jsonl` | касты в PvP/по боссам | liveBoss, lat50/95 |
| `BotAi-director.jsonl` | m0/wars/gini series | behavior |
| `war_event` | KPI: incidents24/pk24/mass24/bossHunts/zones | дашборд |
| `council_decision` | вердикты совета | дашборд |
| `llm_call_log` | calls/tokens/degraded/cache + `duration_ms` (M39) | дашборд tokens, p50/p95 |
| `bot_grudge`/`clan_wars`/`war_chest` | обиды/войны/казны | дашборд KPI |
| `BotAi-dashboard.json` | весь payload (обновление 1с) | l2admin |
| `BotAi-kills24.json` | rolling-24h kill-ledger (M48): сайдкар экспортёра, диффы `SUM(characters.pvpkills/pkkills)` 1 раз/с; переживает size-ротацию events.jsonl (окно — десятки минут при текущем потоке, никогда 24ч), где прежний «24h»-счёт был зеркалом последней ротации | l2admin pvpKills24/pkKills24 |

### 9.3 Главные пробелы — ЗАКРЫТЫ (M39, l2admin → BotAi World → Features)

Новые источники (M39): пять минутных строк `BotAi hunts:/states:/goals:/hostility:/retreat:`,
колонка `llm_call_log.duration_ms`, страница **Features** в l2admin (слои L0–L4 + сквозные).

| Было пробелом | Стало |
|---|---|
| 1. `_hunts.size()` + воронка охот | строка `hunts:` (active/max, assigned→engaged→killed/expiredIdle/Stale/wiped/closed/dropped/migrated, marchAvgMin) + карточки L4 |
| 2. Распределение FSM/Goal по населению | строки `states:` (+osc-осцилляции) и `goals:`, гистограммы-бары на Features |
| 3. FocusBus claim-отказы + HostilityReason выбранных целей | `focusDenied` в `goals:`, строка `hostility:` (счётчики выбранных целей) |
| 4. Латентность LLM и длительность rampage — перцентили | `duration_ms` в llm_call_log (p50/p95 на Features) + rampage life/victims p50/p90 из лога |
| 5. Assembly-time масс-битв, hot-триггеры по типам | парсинг `mass: battle START … assembly Ns` и `hot: reason=` (Features) |
| 6. Гистограмма occupancy якорей | топ-8 прибытий ZONE_ENTER за 2ч (Features) |

Также в Features: retreat-причины (hp/leader/outnumbered — эпизоды по rising edge,
M40), воронка засады (rolls→classified→converted), chain-cap топ-рецидивисты,
council-воронка (applied/fallback/rejected из council_decision),
geo/GK/zerg/keep-warm/merc-счётчики за 24ч.
Урок M40: первая версия retreat-счётчика тикала каждый тик здоровой партии и
клеймила спокойствие как «outnumbered» (356k за 12 мин) — доля причины теперь
считается только по реальным эпизодам отхода.
Урок M42 (третий раз тот же класс): ambush-гейджи считали тики, не эпизоды
(2.3M «срабатываний» за 20 мин при 4.5k реальных AMBUSH_STARTED) — теперь бот-минуты.
Правило: **гейджи считают эпизоды, никогда тики** (ASCENDS → retreat-причины → ambush).
Там же закрыта утечка гистограмм: cold-detach (churn keep-warm/geo-bench) не
освобождал gauge'ы — сумма состояний росла до 2× популяции (refactor-бут 18:46).

### 9.5 l2admin: пер-ботовый статус и страница Status & dreams (BOT-2026-077)

Источники — уже собранные данные, новых зондов нет: ранги/архетипы/мечты/соперники
— из `stats_json` БД (свип раз в минуту, watch-цикл только ресериализует),
события — decisions-журнал (окно 24ч), казны — `clans[]` снапшота, здоровье —
stdout текущего бута. Экспорт: `gen-dashboard.py` → `BotAi-dashboard.json`
(`botStatus`/`crowns`/`archetypes`/`dreams`/`enchantHist`/`bootEvents`/
`worldHealth`/`clansHealth`), selftest — `--selftest` (правила корон с
тай-брейками и «одна корона на бота», счётчики событий по строкам журнала).

Поверхности: страница **Status & dreams** (короны M55, распределения архетипов
M56 и мечт M58, давление соперников M57, энчант-гонка M52, кланы M50, здоровье
мира с бута: дедлоки M53/пропуски периодики M59/SEVERE), колонка **Rank** в
ростере ботов (ранг + дельта за пасс) и секция **Status** в карточке каждого
бота (ранг, композит, дельта, архетип, корона, мечта, имена соперников).

---

## 10. Сводка проверки корректности

**Live-верифицировано** (окна наблюдения на стенде): капы погонь M28/M30/M31; вся线性ка
охот M5-M37 (последний кейс: 8 зомби = MAX_CONCURRENT, тишина 36ч → после фикса конвейер
жив); цикл убийцы M35a/b/c (ASCENDS→claims→FELL→karma=0 в БД немедленно); zerg-evasion;
rb-kills (4 за первые 25 мин после рестарта 20 дек); keep-warm 497-500; council fallback
при 429; geo-эскалация; PK-патрули; anti-camp миграции.

**Открытые риски из код-ревью** (не баги, но требуют чистки при росте аптайма;
сверено с кодом после R10b):
- ~~FocusBus / HotTriggers / MercService рост карт~~ — **закрыто R10** (prune на месте,
  красные харнессы до фикса).
- Осталось без пруна: PresenceRegistry (`_lastAnchorByParty` — есть remove на leave,
  нет TTL), GeoHealer (`_obs` — нет remove), GeoLearned (`_arrivals` без кэпа, EMA
  дрейф к старым) + молчаливые IOException, SpotClaims (`_lastUltimatum`),
  ContestPunish (мёртвые партии).
- WorldDirector `_eventActive`: `eventFinished()` существует, но **вызовов нет** —
  залипание остановит calm-события.
- CouncilLedger: `State.lastCallMs` один на клан — любой decision-point блокирует
  все точки клана на кулдаун (подтверждено кодом после R6).
- CouncilDecision-парсер не JSON (ленient by design — LLM-выход).
- SelfTestScripts хардкодят пороги, зеркальные конфигу (рассинхрон при ретюнинге).
- ~~2 фейла RbPlanTest~~ — **закрыто S0** (ожидания обновлены под M18/M5-взвешивание;
  run_all зелёный).
- Гейджи-инвариант (урок M42): любой новый per-bot счётчик обязан освобождаться на
  **обоих** путях detach (offline и null-detach) — проверять при добавлении.
