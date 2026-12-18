# Wi 2.1 persistence-core — SQL-схема, DAO, миграции

- **Спека:** self-approved (делегация владельца 2026-12-16, 9 ч).
- **TDD:** Прил. B (DDL), §6 (черты/обиды/отношения), §15 Фаза 2 п.1; §0.1 п.7 (данные сборки приоритетнее).
- **Ветка:** `feature/phase-1-kernel` до закрытия Фазы 1, далее `feature/phase-2-mind`.

## Что строим

1. Миграции в dev-схеме `l2jmobiusinterlude_dev`: таблицы Прил. B **по одному Wi по мере надобности** — здесь только `bot_profile`, `bot_grudge`, `bot_relations` (war_* придут в Фазе 3). Отклонение: `clan_grudge`/`clan_war`/`war_event`/`war_chest` переносятся в Фазу 3 — в Фазе 2 нет кланов-инициаторов, пустые таблицы не тестируемы.
2. `com.livingworlds.botai.persistence`: `BotProfileDao`, `GrudgeDao`, `RelationsDao` — plain JDBC поверх HikariCP-пула сервера (`DatabaseFactory`), как существующие DAO сборки. Ноль ORM.
3. `ProfileService` (in-memory кэш bot_id → профиль, ленивая загрузка, запись dirty-профилей раз в `profileFlushSec`): ядро тиков не ходит в БД на тике.
4. Сидирование: при пустой `bot_profile` — сгенерировать профили для материализуемых ботов (детерминированный PRNG от bot_id, черты 0.2–0.8, `is_leader` по старшинству партии).

## Приёмочные тесты (красные до реализации)

- `ProfileDaoTest` (main()-харнесс, требует dev-схему; в run_all помечен `SKIP_WITHOUT_DB=1`): create → read-back roundtrip; UPDATE полей; кэш flush пишет dirty.
- `GrudgeDaoTest`: insert grudge(victim,killer,severity) → listOpenFor(victim) → settle → исчезает; decay-фильтр по `decay_at`.
- `RelationsTest`: upsert trust ±, диапазон −100..100 клампится, bot_a<bot_b нормализация.
- `verify-persistence.sh`: AC1 сборка; AC2 харнессы; AC3 boot сервера с включённым botAi → таблицы существуют, профили засеяны (`SELECT COUNT(*) >= 100` после материализации), рестарт сервера → обида, записанная перед рестартом, читается (`обида переживает рестарт`, DoD Фазы 2, раннее свидетельство); AC4 surgical + конфиги чисты.

## Границы

- Не трогаем существующие таблицы Living Worlds (living_population_*).
- Никаких FK на living-таблицы: bot_id — objectId персонажа, жизнь профиля длиннее сессии.
- Миграции — `scripts/botai-migrate.sh` (idempotent, `CREATE TABLE IF NOT EXISTS`), версия фиксируется в журнале.
- LLM/соц-слой не задействован.
