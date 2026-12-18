# Wi [PHASE-1.4] assist-protocol
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «Ассист-протокол и фокус-огонь»
**Зависимости:** Wi 1.2 (FSM), Wi 1.3 (L1-скоринг, hostileNearby в стимуле)
**Статус:** на гейт владельцу (вместе с ревью Wi 1.2/1.3).

**Цель:** партия бьёт одну цель: лидер держит focusTarget (§12.2), транслирует участникам, члены в ASSIST атакуют её; ≥80% урона партии приходится на фокус-цель (DoD фазы); вероятностное следование по дисциплине.

**Контекст (карта/факты):** партии живых ботов уже существуют (PhantomPartyManager, living parties); касты — `PhantomCombatActions.execute(Player, Creature focus, PlayState, CastAction, physical)` с их реакцией/задержками; Wired-ASSIST состояние уже в FSM (1.2, стаб); L1-скан (1.3) уже резолвит цель лидера (`leaderTargetObjectId`) для focus-флага.

**Дизайн-решения:**
- **FocusBus (game-free):** `layers/FocusBus` — in-memory шина фокуса партии: `publish(partyId, leaderId, targetObjectId, expiresAtMs)` / `current(partyId)` (null при истечении TTL `focusTtlMs` — смерть/исчезновение цели проверяет публикатор); чистая, тестируемая харнессом.
- **Лидер (адаптер):** на L1-тик: если `_bestTarget != null` и бот — лидер партии (party.getLeader() == player) → `FocusBus.publish(...)`. Смена: смерть цели (target.isDead() / исчез из knownlist) → перепубликация по новому скорингу.
- **Член (адаптер):** на L1-тик читает `FocusBus.current(partyId)` → TargetFacts.focus=true уже работает (1.3); стимул focusTargetPresent → FSM FOCUS_FIRE (1.2) → executor ATTACK_TARGET по `World.getInstance().findPlayer(objectId)`.
- **Executor кастов (закрытие defer 1.2):** ATTACK_TARGET/ASSIST_FOCUS → `player.getAI().setIntention(Intention.ATTACK, target)` (движковая атака — скиллы PhantomCombatActions НЕ трогаем: их PlayState-цикл принадлежит PvE-драйверам; PvP-атака через движковый AI, как у buddy-ботов сборки); HEAL_LOWEST → `target` = союзник с min HP, `useMagic` хил-скилла из шаблонов класса, если есть; reaction delay: планирование через `player.getAI()` уже асинхронно, дополнительный лаг не вводим (движковая атака сама инерционна).
- **Дисциплина:** `layers/Discipline` — детерминированная функция `follows(seed, disciplinePct)` (seeded Random по botId+tickBucket): член с вероятностью discipline игнорирует фокус-приказ этот цикл (своё решение по L1). Черты личности — Фаза 2; до них discipline = `DISCIPLINE_DEFAULT` из конфига (Прил. E проверить; иначе добавить 0.9).
- **GRUDGE/SPOT_CONTEST hot-проводка (закрытие отклонения 1.3):** легальность по cold-структурам через livingBotId → ColdBot (PhantomLivingAdapter API) — grudge клана бота к клану цели (`LivingClans`/`ClanGrudges` запрос по кланам) и spot-contest (та же зона охоты + спор). Если API cold-структур окажется глубже одного вызова — переносим в Wi 1.5 с записью в журнал (критерий честности: попытка задокументирована).

**Anti-scope:** PURSUE (1.6), анти-зерг retreat (1.5), формации, LLM.

**Критерии приёмки (проверяемые):**
1. Красный до: `tests/java/FocusBusTest`+`DisciplineTest` не компилируются; `scripts/verify-assist.sh` падает.
2. `FocusBusTest`: publish/current/TTL-истечение, перезапись при смене цели, изоляция партий, null-безопасность.
3. `DisciplineTest`: вероятность = частоте на 10k seeded-бросков (±2%), детерминизм (тот же seed → та же последовательность), discipline=0/1 границы.
4. **Стенд-бой (ключевой AC):** сценарий `scripts/assist-scenario.sh`: две партии по 3 бота материализуются рядом (living-measure + ручной спавн через тест-хук бота или форс флага/кармы цели), флаг цели включается → лог-анализ за N минут: доля тиков атаки участников по focusTarget ≥ `focusShareMin` (0.8 DoD) — считаем по EventDispatcher ON_ATTACK события ботов (listener в тест-модуле-стиле, через новый game-free счётчик, питаемый адаптером); 0 SEVERE/FATAL. Если форс флага на безголовом стенде невозможен штатно — дев-хук `botAiForceHostile pairId` (BotAi.ini, дефолт выкл) для селфтест-режима цели; критерий остаётся.
5. Инвариант: java diff = botai/** + GameServer ≤1 line; master-флаги BotAi.ini в HEAD = False (сверка значений — урок инцидента); run_all базлайн.

**Тест-план:** acceptance: `scripts/verify-assist.sh` (FocusBusTest, DisciplineTest, стенд-бой); unit в run_all.

**Оценка:** FocusBus ~80, Discipline ~60, адаптер/executor ~200, сценарный скрипт ~120, харнессы ~200.
