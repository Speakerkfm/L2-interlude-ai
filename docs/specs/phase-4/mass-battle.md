# Wi 4.5 — Массовый бой: rally-сбор офицера и волны (§12.5, §9.8 A5)

## Цель
При ACTIVE-войне кланов офицер созывает партии: сбор ≤ `assemblyGraceMin`,
выдвижение через GK к rally-якорю (фронт = якорь пересечения присутствия),
старт при обеих сторонах в `battleStartRadius`, волны engage/flank/reserve.
Исход — `war_event (event_type='MASS_BATTLE')`; KPI `assembly_time` ≤ 15 мин.

## Механика
1. **Триггер (MassPlan.shouldCall):** война ACTIVE между кланами A и B
   (движковое состояние Wi 3.4) + ещё не было масс-боя этой пары за
   `massBattleCooldownMin` (дефолт 240) + у каждой стороны ≥
   `massBattleMinParties` (дефолт 2) живых горячих партий.
2. **Rally-якорь:** якорь тира сторон с максимальным суммарным присутствием
   A+B (PresenceRegistry) — «фронт» §9.8 A5.
3. **Сбор:** партии стороны завершают зацепку ≤ `assemblyGraceMin`
   (дефолт 3, стенд 1) → GK-телепорт к rally (движковый
   teleportTo/GK-тайминг; на стенде — прямой телепорт, маскировка §13
   допускает GK-паттерн) → mark assembled.
4. **Старт:** обе стороны имеют ≥ `massBattleMinParties` собранных в
   `battleStartRadius` (дефолт 2000) → MASS_BATTLE ACTIVE: существующий
   конвейер враждебности (война = легальные цели) даёт бой; волны —
   поочерёдный набор целей (engage → flank → reserve) через задержки
   `waveDelaySec` (дефолт 20).
5. **Исход:** суммарные смерти сторон за окно `massBattleWindowMin`
   (дефолт 10) → war_event MASS_BATTLE (winner = сторона с меньшими
   потерями, participants = число участников, spot = rally) + возврат
   партий к фарму.
6. Анонсы: sendMessage сторонам («Сбор у <rally>»), клановый канал — как
   у announceWar. LLM не участвует (§7.6 — «Всё детерминировано»).

## Acceptance (verify-mass.sh)
- **AC1** юнит MassBattleTest (game-free): shouldCall (гейты войны/кулдаун/
  численности), выбор rally по присутствию, старт-условие
  battleStartRadius, учёт assembly_time ≤ 15 мин норматива.
- **AC2** стенд 20 мин (стенд-рычаги: war primer SQL — движковая война пары
  кланов, grace 1 мин): ≥1 rally-анонс, ≥1 GK-выдвижение (телепорт-строки),
  сбор к окну; если стороны сошлись — MASS_BATTLE в war_event.
- **AC3** INFO-путь честный: если численность не набралась — строка
  «сбор отменён» с причиной; assembly_time замеряется и логируется.
- **AC4** хирургичность + конфиги чистые.

## Конфиг (Прил. E)
massBattleEnabled=true, massBattleCooldownMin=240, massBattleMinParties=2,
assemblyGraceMin=5 (Wi 0.6 Прил. E), battleStartRadius=1200 (Wi 0.6 Прил. E), waveDelaySec=20,
massBattleWindowMin=10.
