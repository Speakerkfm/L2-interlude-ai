# Wi [PHASE-1.5] retreat-antizerg
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «Отступление/регрупп + анти-зерг»
**Зависимости:** Wi 1.2 (RETREAT/REGROUP в FSM), Wi 1.3 (L1), Wi 1.4 (FocusBus/стимул)
**Статус:** на гейт владельцу (вместе с ревью Wi 1.4).

**Цель:** сигналы retreat по §12.3 (суммарный HP% партии / гибель лидера / численный перевес врага), safePoint-отход и REGROUP-решение; анти-зерг меры §12.4 (overkill-контроль лимитом атакующих, engage-jitter).

**Контекст:** FSM уже умеет RETREAT (липкость до safePoint) и REGROUP-гейт по aliveCount (Wi 1.2); L1 даёт hostileNearby/дистанцию; FocusBus публикует цель; движковый pathfinding и GeoEngine.getValidLocation доступны; `RETREAT_ENEMY_ADVANTAGE=1.5`, `RETREAT_HP_PCT=35`, `REGROUP_MIN_ALIVE=6` уже в BotAiConfig.

**Дизайн-решения:**
- **Game-free ядро:** `layers/RetreatSignal` — чистая функция сигнала: `shouldRetreat(partyHpSumPct, partySize, leaderAlive, aliveCount, enemyCount, enemyAdvantageThreshold, hpThreshold)` → boolean: `partyHpAvg < RETREAT_HP_PCT || !leaderAlive || enemyCount > partyAlive * RETREAT_ENEMY_ADVANTAGE` (перевес числом);
- **safePoint (game-free):** `layers.SafePoint.of(selfX, selfY, selfZ, hostileX, hostileY, hostileZ, minDist)` — точка на луче от врага (как кайт, но дальше: `RETREAT_SAFE_DIST`), гео-валидация в адаптере через getValidLocation; «за гео-препятствием/мирная зона» — упрощение до дистанционного луча в Фазе 1 (отклонение: поиск мирной зоны по TownManager — к Фазе 2), задокументировать;
- **REGROUP-решение (game-free):** расширение стимула: решение «возврат или домой» = `layers.RegroupDecision.decide(aliveCount, lossesPct, minAlive)` → RETURN/HOME — подаётся в FSM только логом/состоянием (движение回家的 — Wi 1.6 pursue/маршрут); Phase 1: REGROUP выходит по aliveCount-гейту как сейчас;
- **Анти-зерг overkill:** FocusBus дополняется счётчиком атакующих цель: `FocusBus.claim(partyId, botId, targetId)` / лимит `MAX_ATTACKERS_PER_TARGET` (Прил. E проверить, иначе добавить=3): превышение → бот берёт следующую по L1-скорингу цель (`pickBest` с исключением занятых);
- **Engage-jitter:** задержка входа в атаку 200–800 мс (§12.4/§13): адаптер при переходе PATROL→ENGAGE планирует атаку через `engageJitterMs` (seeded по botId: 200+hash%600) — через существующий планировщик ядра (короткая отложенная задача) или простой флаг «первый тик после перехода — пропустить атаку» (бюджетно; выбрать при реализации по простоте);
- **Адаптер:** partyHp/leaderAlive/enemyCount — из реального скана (или синтетики assist-смоука); safePoint считается раз при входе в RETREAT и держится до достижения (стимул atSafePoint = дистанция < `SAFE_POINT_RADIUS`).

**Anti-scope:** формации спреда (полные — Фаза 2), массовый бой/волны офицера (§12.5 — Фаза 2), PURSUE (Wi 1.6), ребафф в REGROUP (существующие драйверы уже баффают).

**Критерии приёмки (проверяемые):**
1. Красный до: `tests/java/RetreatSignalTest`+`OverkillTest` не компилируются; `scripts/verify-retreat.sh` падает.
2. `RetreatSignalTest`: каждый из трёх источников сигнала (HP-порог, гибель лидера, перевес 1.5×) даёт retreat; границы (ровно порог / ровно 1.5× / лидер жив) — нет; пустые/нулевые входы не роняют.
3. `OverkillTest`: цель берёт ≤ N атакующих; N+1-й клейм отклоняется и получает следующую цель по скорингу; освобождение по TTL/смерти; изоляция партий.
4. `SafePointTest`: точка дальше от врага, чем бот; в радиусе луча; детерминизм.
5. Стенд: ASSIST-смоук расширяется сценариями retreat (синтетика: partyHp низкий → FSM RETREAT в логах переходов ростера… — либо отдельный RETREAT-смоук): ≥1 бот логирует RETREAT→REGROUP, overkill-счётчик показывает переназначение; 0 SEVERE/FATAL.
6. Инвариант: java diff = botai/** + GameServer ≤1; master-флаги False; run_all базлайн.

**Тест-план:** acceptance: `scripts/verify-retreat.sh`; unit: RetreatSignalTest, OverkillTest, SafePointTest (run_all).

**Оценка:** RetreatSignal ~50, SafePoint ~60, FocusBus-клеймы ~60, jitter ~40, адаптер ~120, харнессы ~260, verify ~110.
