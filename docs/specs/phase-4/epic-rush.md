# Wi 4.3 — EPIC_RUSH: эпик-расы (§9.2 верхний ряд + Queen Ant/Core/Orfen)

## Цель
Клановые партии охотятся на гранд-боссов (Antharas/Valakas/Baium/Frintezza/
Sailren/Zaken; нижний ярус Queen Ant/Core/Orfen — контент средних кланов):
двое претендентов на окно → столкновение до/после респа → `war_event
(event_type='EPIC')`. DoD-свидетельство: контест двух кланов на эпике.

## Данные (проверено)
`grandboss_data` = 9 боссов (координаты, respawn_time=0 на стенде → живы при
буте). Живость в мире: скан `World.getVisibleObjects()` → `GrandBoss` +
`!isDead()` (9 объектов, раз в минуту — дёшево). Уровень — `npc.getLevel()`;
банды партий покрывают QA 40 / Zaken 60 / Baium 75+ органично (±7).

## Механика
1. **Унификация с Wi 4.2:** `_rbAssignments`/`_rbTargets` сливаются в
   `Map<Long partyKey, Hunt>`; `Hunt(bossId, anchorKey, name, level, x, y, z,
   epic)`; адаптерная ветка одна: goal = `EPIC_RUSH` | `RAID_BOSS`, атака
   `GrandBoss`/`RaidBoss` по `npc.getId() == bossId`.
2. **epic-правила** (поверх RbPlan.pickParties): кап
   `epicMaxParties` (дефолт 2), радиус `epicHuntRadius` (дефолт 60000 — входы
   эпиков далеко), глобальный кап включает RB-охоты (общий
   rbHuntMaxConcurrent).
3. **Исход:** эпик исчез из живого набора → war_event EPIC (winner-клан из
   детерминированной карты при наличии, participants=3), освобождение партий
   с кулдауном 90 мин; вайп партии у эпика — бенч 1 ч (как RB).
4. **Столкновение:** две партии у эпика → mutual contest (существующий
   механизм Wi 4.2: ultimatum + _contestPartyKey → L1 PvP). Клановость для
   DoD — из карты Wi 3.4 (лог-строка кланов в rb-contest).
5. Живые игроки у эпика — конкуренты §8.6. LLM не участвует (§7.6).

## Acceptance (verify-epic.sh)
- **AC1** RbPlanTest зелёный (правила переиспользованы) + компиляция.
- **AC2** стенд 20 мин: ≥1 epic-назначение (`assigned epic-`), ≥1 travel к
  `epic-*`, SEVERE=0, ростер стабилен.
- **AC3** контест у эпика (rb-contest строка с epic-*) ИЛИ честная INFO
  «одна партия»; war_event EPIC — INFO (за 20 мин эпика не убить).
- **AC4** хирургичность + конфиги чистые + RbPlanTest в run_all не сломан.

## Конфиг (Прил. E)
epicHuntEnabled=true, epicMaxParties=2, epicHuntRadius=60000.
