# Wi 5.8 — Триггеры cold→hot (решение владельца: 7 из 17)

Статус: SPEC (самосогласовано под делегацией; ретроспективное ревью на REPORT-гейте).
Все триггеры — надстройки над публичным API `PhantomManager.setBotHot(name,true,…)`
/ `pin`; бюджет hot-слотов обязателен (никто не обходит maxHotBots).

## Триггеры (id: условие → действие)

1. **WAR_RESERVE** — офицерский вызов масс-боя, а участников-в-hot меньше
   minParties → будит до K холодных участников клана-фронта (бюджет-приоритет).
2. **RAID_CALL** — респ RB/эпика в диапазоне уровней клана (пул Hunts жив) →
   будит ближайшую по якорю холодную партию под охоту.
3. **ECONOMY_CALL** — казна клана < warReserve при активной войне → будит
   N фармеров клана (сбор средств), N ≤ 3, кулдаун 1 ч.
4. **AVENGE** — grudge к живому игроку severity ≥ avengeGrudgeMin → клан
   жертвы будит до 2 мстителей к текущему якорю жертвы.
5. **ZONE_HANDOFF** — игрок «живёт» в зоне (присутствие ≥ 10 мин, считаем по
   зонам PresenceRegistry или буква-в-буква: время в knownlist-зоне) → мягкий
   прогрев зоны: до zoneCapacity холодных ботов зоны, проверка раз в 5 мин.
6. **TIER_RITUAL** — cold-бот пересёк границу тира (level % 20 == 0 в
   cold-обновлении) → короткое горячее окно 5 мин (город/Class Master/
   закупка), затем обратно.
7. **KPI_TOPUP** — режиссёр видит метрику ниже KPI-цели (incidents/h <
   kpi.pvpIncidentsPerHour × 0.5) → будит busiest-дефицитных участников
   (до 20/цикл) в PRIME-окно.

## Общие правила

- Единый `HotTriggers` (game-free): `decide(TriggerFacts) → List<HotRequest(botName, reason)>`,
  внутри — бюджет hot-слотов (shared counter на цикл), кулдауны на
  триггер+бота, приоритеты: WAR_RESERVE > AVENGE > RAID_CALL > KPI_TOPUP >
  ECONOMY_CALL > ZONE_HANDOFF > TIER_RITUAL.
- Проводка: периодический блок (раз в 60 с) собирает TriggerFacts из уже
  существующих структур (MassState, Hunts, WarChestDao, grudges, presence,
  director snapshot) и исполняет запросы через setBotHot.
- Каждый исполненный триггер логируется: `BotAi hot: reason=WAR_RESERVE bot=X`,
  событие `HOT_TRIGGER` в jsonl (reason, botId).
- Конфиг: `hotTriggersEnabled` (False в коммите), `hotTriggerBudget` (=10/цикл),
  `zoneHandoffMinutes` (=10), `kpiTopupFloor` (=0.5).

## AC

- **AC1 (unit)** `HotTriggersTest`: каждый триггер срабатывает по фактам и
  молчит без них; бюджет режет очередь (10 мест, 15 запросов → 10, в
  порядке приоритета); кулдаун бота удерживает повтор.
- **AC2 (stand)** 12-мин смоук с hotTriggersEnabled=True и стенд-рычагами
  (война запраймита, эпик-спавн): ≥1 строка `BotAi hot: reason=`, ≥1 событие
  HOT_TRIGGER в jsonl, SEVERE=0.
- **AC3** контроль: без рычагов (мирный смоук) — ноль триггеров.
- **AC4** хирургичность, мастер-флаг off, конфиги чистые, run_all регистрация.

## Не входит

Обход maxHotBots (никогда), таргетинг живых игроков триггерами кроме AVENGE
(это ответ на их действия, §10.4).
