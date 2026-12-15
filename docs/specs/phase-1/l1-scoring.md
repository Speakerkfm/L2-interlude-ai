# Wi [PHASE-1.3] l1-scoring
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «L1 utility-скоринг целей»
**Зависимости:** Wi 1.2 (L0CombatFsm, CombatStimulus)
**Статус согласования:** спека написана и принята агентом по явной делегации владельца (2026-12-15, «решения на своё усмотрение, работу не останавливать»); на ревизию владельцу при возврате вместе с отчётом Wi 1.2.

**Цель:** каждая секунда бот выбирает легальную цель по формуле §4.3 и питает ею L0-стимул (`hostileNearby`/`hostileDistance`/`focusTargetPresent`) — PvP-контур FSM перестаёт быть dormant.

**Контекст (карта/факты):** враждебность без войны — источники сборки: `ClanWars` (статусы), `SpotDisputes` (контест спота), `ClanGrudges` (обида), PvP-флаг/карма цели (`player.getPvpFlag() > 0`, `player.getKarma() > 0`), AMBUSH (§9.7 — Фаза 2, черты). Knownlist-only (N7): кандидаты только из `forEachVisibleObjectInRange(ATTENTION_RADIUS)`; цели ниже `MIN_PVP_LEVEL` — до скоринга. Живые игроки 20+ наравне с ботами (§10.4).

**Дизайн-решения:**
- **Game-free ядро:** `layers/TargetFacts` (record: targetId, level, gearTier, classWeight, distance, hpPct, hostility: HostilityReason, grudge, focus, called) + `layers/HostilityReason` (enum: NONE, CLAN_WAR, SPOT_CONTEST, GRUDGE, FLAGGED_PK, AMBUSH) + `layers/L1TargetScoring`:
  - `double score(TargetFacts t, Weights w)` — формула §4.3: `w_threat*threatOf + w_focus*isFocus + w_dist*(1-dist/R) + w_lowhp*(1-hpPct) + w_grudge*grudge + w_call*called`; threatOf = нормированный `level*0.5 + gearTier*0.3 + classWeight*0.2`;
  - `Optional<TargetFacts> pickBest(Stream<TargetFacts> candidates, Weights w, int minPvpLevel, int radius)` — фильтр NONE/уровня/радиуса, максимум score, детерминированный tie-break по меньшему targetId;
  - `Weights` — record с дефолтом из BotAiConfig (§6.1 черты личности модулируют веса — Фаза 2, хук = параметр).
- **Адаптер (стенд):** L1-каденс — каждый L0-тик считает `ctx.tickCount()`-подобный счётчик (поле адаптера), пересчёт цели раз в `L1_PERIOD_MS` (дефолт 1000, config `l1PeriodMs` уже есть? — проверить; иначе добавить). Сканирование knownlist: для каждого видимого Player — собрать TargetFacts (hostility по источникам сборки, перечисленным выше), передать в pickBest, закэшировать `bestTarget` → стимул 1.2 получает `hostileNearby/focusTargetPresent` (фокус = цель ассист-протокола Wi 1.4; до него focus=false, кроме лидера партии: его цель = фокус).
- **Не трогаем:** самозащиту сборки (PvP-ответы PhantomPvpDriver остаются), кланы, LLM.

**Anti-scope:** ассист-трансляция фокуса партии (Wi 1.4), PURSUE (1.6), AMBUSH/черты (Фаза 2), PresenceRegistry (A2, Фаза 2).

**Критерии приёмки (проверяемые):**
1. Красный до: `tests/java/L1ScoringTest` не компилируется; `scripts/verify-l1.sh` падает.
2. `L1ScoringTest` зелёный: (а) каждый вес меняет победителя против нейтрального базлайна (w_focus/w_lowhp/w_grudge/w_call/w_dist по очереди); (б) threatOf монотонен по level/gearTier/classWeight; (в) нелегальные (NONE) и < MIN_PVP_LEVEL отфильтрованы даже с максимальным score; (г) дистанция за R → 0 вклада, фильтр по радиусу; (д) пустой поток → empty; (е) tie-break детерминирован (меньший id); (ж) веса читаются из BotAiConfig (override меняет победителя); (з) отрицательные/NaN-факты не роняют.
3. Стенд-смоук (`verify-l1.sh`, 10 мин, living-measure, botAiEnabled, БЕЗ selftest): L1-сканирование работает на пустом множестве (лог `BotAi L1: scanned N, legal 0` хотя бы раз, N≥1 при 20+ ботах рядом в спавне? — иначе просто 0 SEVERE/FATAL), 0 SEVERE/FATAL; конфиги восстановлены (хэши до/после).
4. Инвариант: java diff = botai/** + GameServer ≤1 line; run_all базлайн.

**Тест-план:** acceptance: `scripts/verify-l1.sh`; unit: L1ScoringTest (run_all).

**Оценка:** TargetFacts+Reason+Scoring ~200 строк, адаптер ~120, харнесс ~180, verify ~90.
