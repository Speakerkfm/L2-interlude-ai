# Wi 3.2 — ClanBridge: клановые агрегаты для совета (§7.3 world_brief)

**Статус:** SPEC (self-approved, делегация 9ч).
**Ключевое дизайн-решение (§0.1.7 — данные сборки побеждают):** сборка уже имеет полный клановый слой живых ботов (`LivingClans`, `ClanWars` ~800 строк с declare/peace/альянсами, `ClanGrudges`, казна `ClanGoals`). Wi 3.2 **не строит параллельную систему** — строит читающий мост в формат §7.3 + таблицу аудита решений.

## Состав

1. **Миграция `sql/botai-003-council-decision.sql`**: `council_decision` по Прил. B (clan_id, decision_point, action, params_json, confidence, rationale, verdict, reject_reason). Кланы/войны/казна — собственность движка, своих таблиц НЕ заводим (отклонение от Прил. B зафиксировано).
2. **`social/ClanBrief`** (game-free, чистый): строит `world_brief` JSON из примитивов:
   - вход: записи `{clanId, name, power, treasury, warWith[], grudges{enemy→sum}, hotSpots[]}` + subjectClanId;
   - выход: `{"power_self":N,"power_neighbors":{...},"treasury":N,"active_wars":[...],"top3_grudges":[...],"hot_spots":[...],"LEGAL_ACTIONS":[...]}`;
   - бюджеты §7.6: brief ≤ `LLM_BRIEF_MAX_TOKENS` (700; контроль по chars/4, обрезка соседей по убыванию силы), persona ≤ `LLM_PERSONA_MAX_TOKENS` (120);
   - детерминизм (сортировки), никакой магии.
3. **`social/ClanSensor`** (стендовая проводка в BotAiBootstrap, Wi 3.3 подключит): собирает вход ClanBrief из движка: `ClanTable` + `ColdBot.getClanId()/getLevel()` → power = средний уровень × размер; войны `Clan.getWarList()`; обиды из `ClanRules.Book` движка; казна из кланового склада.
4. **DAO `CouncilDecisionDao`**: INSERT советов (включая REJECTED с причиной, §7.4.6).

## Приёмочные критерии

- **AC1 (красный):** `ClanBriefTest`: (a) JSON содержит все поля §7.3 и парсится; (b) subject с войной и топ-обидой отражены; (c) brief длиннее бюджета обрезан: не более 12 соседей, топ-3 обиды, токен-оценка ≤ 700; (d) persona ≤ 120 токенов; (e) детерминизм — два вызова байт-в-байт.
- **AC2:** `CouncilDecisionDaoTest`: insert + чтение, verdict FALLBACK/REJECTED/APPLIED, restart-устойчивость (та же схема, паттерн Wi 2.1).
- **AC3:** `botai-migrate.sh` применяет 003 идемпотентно.
- **AC4:** хирургичность + run_all базовая линия.

## Anti-scope

- FSM VENDETTA/ATTRITION, кулдауны 12 ч, warReserve — Wi 3.4.
- Вызовы LLM и guardrails — Wi 3.3.
- Создание/роспуск кланов — движок уже умеет (`LivingClanMembership`).
