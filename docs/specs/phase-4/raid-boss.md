# Wi 4.2 — RAID_BOSS: рейд-боссы нижнего пояса 20–76 (§9.2)

## Цель
Партии нижнего пояса охотятся на обычных рейд-боссов сборки: честный таймер
респа (raidboss_spawnlist.respawn_time), 1–2 партии на окно, контест за босса
той же механикой §9.1 (ультиматум → бой/отход), исход — `war_event
(event_type='RAID_BOSS')`.

## Данные (проверено)
`raidboss_spawnlist`: 192 RB, respawn_delay 129600±86400 с (36±24 ч),
координаты loc_x/y/z; уровень — из NPC-темплейта спавна.
`RaidBossSpawnManager.getSpawns()` → Map<bossId, Spawn>; живость —
`getLastSpawn() != null && !isDead`.

## Механика
1. **RB-якоря:** `RbAnchors.load()` из raidboss_spawnlist (SQL при init):
   {id, level, x, y, z} c фильтром 20 ≤ level ≤ 76; якорь = `rb-<bossId>`,
   радиус `rbAnchorRadius` (дефолт 2000).
2. **Планировщик** (`RbHuntScheduler`, director, тик 60 с вне тик-пула §5):
   для каждого живого RB — кандидаты = партии в банде уровней ±5 без текущей
   цели (idle/фарм), расстояние ≤ `rbHuntRadius` (дефолт 30000); назначается
   ≤ `rbHuntMaxParties` (дефолт 2) партий на босса: goal=RAID_BOSS,
   travel к rb-якорю → attack RB (PvE через движок, как моб, но isRaid).
3. **Контест:** обе партии у rb-якоря → claim/ультиматум/utility §9.1
   (SpotClaims уже глобален: ключ `rb-<bossId>`); FIGHT → PvP по
   существующему конвейеру; WITHDRAW → отход, победитель дофармит босса.
4. **Исход:** смерть RB с участвующими партиями → war_event RAID_BOSS
   (winner = партия с наибольшим уроном? v1: партия-claim держатель на момент
   смерти; note='rb-<id>-<name>'); смерть в PvP у босса → SPOT_CONTEST-строка
   не пишется (пишется RAID_BOSS, participants обеих сторон).
5. **Кулдауны:** партия не берёт новый RAID_BOSS ≤ `rbHuntCooldownMin`
   (дефолт 90); при смерти партии от RB — бенч якоря на час.

## Границы
- Эпики (grandboss_data) — Wi 4.3, отдельный планировщик.
- Живые игроки у босса — конкуренты: их присутствие у rb-якоря видимо
  через World-скан (existing realCandidates), боты реагируют §8.6.
- Никаких LLM (§7.6: генераторы детерминированные).

## Acceptance (verify-rb.sh)
- **AC1** юнит RbPlanTest (game-free): выбор кандидатов по банде/дистанции,
  cap 2 партии, cooldown, бенч после вайпа.
- **AC2** стенд 20 мин: ≥1 `RAID_BOSS` goal в событиях, ≥1 travel к rb-якорю,
  war_event RAID_BOSS ≥ 1 (если босс убит) или INFO-строка ожидания;
  SEVERE=0; ростер стабилен.
- **AC3** контест у босса: при двух партиях — ультиматум-строка или PvP-бой
  (existing логи), либо INFO «одна партия».
- **AC4** хирургичность + конфиги чистые.

## Конфиг (Прил. E)
rbHuntEnabled=true, rbAnchorRadius=2000, rbHuntRadius=30000,
rbHuntMaxParties=2, rbHuntCooldownMin=90, rbHuntScanSec=60.
