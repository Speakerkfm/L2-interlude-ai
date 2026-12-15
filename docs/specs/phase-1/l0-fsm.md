# Wi [PHASE-1.2] l0-fsm
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «L0 FSM боя»
**Зависимости:** Wi 1.1 (BehaviorKernel, botAiEnabled, living-measure-стенд)
**Цель:** детерминированный конечный автомат боя (14 состояний §4.2) в тиках ядра для hot-ботов: чистая машина переходов, классовые повадки (кайт лучника, хил, зелья), RETREAT/REGROUP/RESPAWN_RUN (одной фразой).

**Контекст (карта/факты):** касты скиллов — `PhantomCombatActions.execute` (+`PhantomCombatController`, LoS через `GeoEngine.canSeeTarget`); кайт-паттерны сборки — `PhantomPvpManager.shouldKite` (PvP, KITE_TRIGGER_RANGE=300/RETREAT 500); зелья — `PhantomCombatPotions`/пороги; гео-мув — `player.getAI().setIntention(MOVE_TO, GeoEngine.getValidLocation(...))`; смерть/респawn hot-ботов — существующий цикл living-pop (не переписываем). FSM обязан сосуществовать с PvE-драйверами сборки (см. скоп).

**Дизайн-решения:**
- **Скоп L0 в Фазе 1 — PvP-контур:** PvE-охота остаётся существующим драйверам сборки (`PhantomHunterDriver` и др.); FSM вступает при наличии легальной враждебной цели/сигнала и в состояниях выживания (RETREAT/REGROUP, зелья). IDLE/PATROL = «нет PvP-стимула → ничего не делать» (не рулим ботом). Это следует из решения владельца «L1/ботай — флагом, фантомные подсистемы не трогаем» и анти-скоупа «не переписывать Phantom-драйверы».
- **Чистая машина (game-free, тестируемо харнессами):** `layers/CombatState` (enum 14: IDLE, PATROL, ENGAGE, KITE, ASSIST, FOCUS_FIRE, HEAL_ALLY, SUPPORT, RETREAT, REGROUP, RESPAWN_RUN, TOWN, SHOP, DEAD) + `layers/CombatStimulus` (record: hostileNearby, hostileDistance, isArcher, isHealer, partyLowestHpPct, retreatSignal, focusTargetPresent, atSafePoint, partyAliveCount, selfHpPct, selfMpPct, dead, inTown, shopDue) + `layers/L0CombatFsm.next(state, stimulus) → Transition(state, actions[])` — вся логика переходов §4.2 (веса/пороги из BotAiConfig: KITE_MIN/SAFE_RANGE, HEAL_START/STOP_PCT, RETREAT_HP_PCT, REGROUP_MIN_ALIVE, POTION_HP/MP_PCT);
- **Действия** — enum `CombatAction` (MOVE_AWAY, MOVE_TO_SAFE, HEAL_LOWEST, ASSIST_FOCUS, ATTACK_TARGET, USE_HP_POTION, USE_MP_POTION, RESPAWN_RUN, NONE) — исполнение на game-стороне адаптером;
- **Адаптер:** `kernel/LivingBotAdapter.tick()` строит `CombatStimulus` из Player/партии/knownlist (только `forEachVisibleObjectInRange`, N7) и исполняет действия: атака/каст — через `PhantomCombatActions` (с reactionDelay 150–400 мс, §13); MOVE_AWAY — geodata-путь от цели; зелья — пороги; RETREAT — к safePoint (точка за лидером); RESPAWN_RUN — после смерти через город/GK (использует существующий механизм возврата living-pop, FSM только держит состояние);
- **Хранение состояния:** map botId→CombatState в FSM (game-free), перtick — один `next()`;
- **Тестовый инжектор стимулов** (dev-only, `botAiSelfTest` в BotAi.ini, дефолт False): прогоняет FSM по сценариям стимулов на материализованных ботах и логирует переходы — интеграционное свидетельство без PvP-источников (реальные цели появятся в Wi 1.3/1.4).

**Anti-scope:** L1-скоринг и легальность целей (Wi 1.3); ассист-протокол и фокус (1.4); PURSUE (1.6); не трогаем PvE-драйверы, кланы, LLM; TOWN/SHOP состояния — только заглушки переходов (наполнение — Фаза 2, L2).

**Критерии приёмки (проверяемые):**
1. Красный до: `tests/java/CombatFsmTest` не компилируется; `scripts/verify-fsm.sh` падает.
2. `CombatFsmTest` зелёный: полная таблица переходов §4.2 покрыта стимулами (каждое правило ≥1 тест-кейсом, включая приоритет retreat над engage, kite-гистерезис kiteMin/kiteSafe, heal-гистерезис start/stop, regroup по aliveCount, DEAD→RESPAWN_RUN→PATROL); недопустимые стимулы не роняют FSM; пороги читаются из BotAiConfig (переопределение в тесте меняет поведение).
3. `PotionThresholdsTest`: USE_HP/MP_POTION ровно по порогам.
4. Стенд-смоук (`verify-fsm.sh`): ботай вкл + selfTest-инжектор: у включённых ботов логируются переходы всех вводимых состояний (≥10 ботов), 15 мин без SEVERE/FATAL; флаг выкл → бут без артефактов BotAI (как Wi 1.1 AC4a).
5. Инвариант: java diff = botai/** + GameServer line (как 1.1 AC4c); run_all базлайн.

**Тест-план:** acceptance: `scripts/verify-fsm.sh`; unit: CombatFsmTest, PotionThresholdsTest (в run_all); интеграционные кайт/ретрит на живых PvP-целях — Wi 1.4/1.8 (DoD фазы).

**Оценка:** FSM+стимул+действия ~250 строк, адаптер ~250, инжектор ~80, харнессы ~220, verify ~80.
