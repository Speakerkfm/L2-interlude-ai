# Wi 4.1 — war_event + контроль спотов: claim и контест (§9.1, §8.6)

## Цель
Партия, фармящая якорь, получает claim (владение спотом); чужаки на claimed-якоре
порождают `CONTEST_SPOT`; ультиматум → бой или отход по utility; исход — строка
`war_event(event_type='SPOT_CONTEST')`. Серия контестов кормит обиды → эскалация
в WAR_REVIEW (цепочка Wi 3.4 уже работает).

## Решения (под делегацией/командой владельца «Приступай к фазе 4»)
- **war_event по Прил. B с отклонением §0.1 п.7:** `war_id BIGINT NULL` (§8.6:
  бескомойные стычки пишутся без войны; движковые войны не имеют наших war_id),
  + `attacker_clan INT NULL, victim_clan INT NULL, note VARCHAR(190)`.
- Claim держит **партия** (botId лидера-соло = ключ партии, прецедент PresenceRegistry
  Wi 2.7), не клан: на стенде кланы — детерминированная карта; в проде claim
  клана пишется колонкой при наличии.
- Ультиматум — чат-анонс шаблоном (движковый announce), без LLM (§8.6: L2-компетенция).

## Механика
1. **Claim:** партия фармит якорь ≥ `spotClaimMinutes` (дефолт 5) непрерывно
   (фарм-строки у якоря) → `SpotClaims.claim(anchorKey, partyKey, level, size)`
   → анонс «Занято: <anchor>» в чат района (announce).
2. **Контест:** L1-скан видит чужую партию на claimed-якоре (враг или нейтрал
   того же тира ±1) и плотность чужаков ≥ `spotContestDensity` (дефолт 2) →
   стимул `CONTEST_SPOT` (причина враждебности уже в Wi 1.3 классификаторе).
3. **Ультиматум:** одна попытка на пару (anchor×partyA×partyB, TTL
   `spotUltimatumCooldownSec` дефолт 600): анонс «Освободите спот» → окно
   `spotUltimatumSec` (дефолт 10) → цель не ушла → ATTACK по решению utility
   (сила сторон × aggression × discipline; ниже порога — отход цели = REGROUP).
4. **Исход:** KILL/DEATH у участников контеста (partyKeys в боевых логах) →
   `WarEventDao.record(SPOT_CONTEST, winner=parтия победителя по числу выживших,
   participants, spot=anchorKey)` + grudge severity +1 (существующий килл-сайт).
5. Серия контестов клан-пары ≥ 3 за час → буст в агрегат обид Wi 3.4
   (автоматически: обиды уже пишутся) — эскалация до WAR_REVIEW не требует нового кода.

## Границы
- Город/мирные зоны глушат контест (прецедент Wi 2.9 town-fix — already in classifier).
- Живые игроки 20+ — конкуренты (§10.4): их партия занимает claim так же
  (через World-скан присутствия у якоря) — v1: только боты в claim-таблице,
  живые видны как «чужаки» (уже есть в realCandidates).
- minPvpLevel и тир-гейт уже в классификаторе (Wi 1.3/2.4).

## Acceptance (verify-spots.sh)
- **AC1** юнит-харнесс SpotContestTest (game-free): claim TTL, density-порог,
  ultimatum cooldown, utility-решение, war_event DAO (dev MySQL, cleanup).
- **AC2** стенд: seed → 15 мин смоук → ≥1 SPOT_CONTEST в war_event, ≥1 ультиматум-анонс
  в логе, SEVERE=0.
- **AC3** эскалация: искусственный grudge-праймер (SQL) не требуется —
  засчитывается существование строк SPOT_CONTEST + обид от этих киллов.
- **AC4** хирургичность: java-diff = botai/** + GameServer ≤1 строка; конфиги чистые.

## Конфиг (BotAi.ini, Прил. E)
spotClaimMinutes=5, spotContestDensity=2, spotUltimatumSec=10,
spotUltimatumCooldownSec=600, spotContestUtilityBase=0.5.
