# Wi 3.4 — WarWiring: совет → движковые войны (исполнение)

**Статус:** SPEC (self-approved, делегация 9ч).

## Состав

1. **Сенсор (BotAiBootstrap, тик экспортёра ×5 = 5 мин)**: `ClanTable.getClans()` → ClanFacts: power = Σ уровней членов / 10; treasury = `clan.getWarehouse()` adena (предмет 57); войны `clan.getWarList()`; обиды — агрегат `bot_grudge` по принципу «клан жертвы против клана убийцы» (botId→clan через hot-Player.getClanId()). Члены-боты: `getMembersCount()`.
2. **Триггер WAR_REVIEW (§7.2)**: для каждой пары кланов с grudge_sum > `WAR_DECLARE_THRESHOLD` и без активной войны, если ledger разрешает и клан имеет ≥ `MIN_WAR_MEMBERS` hot-членов (иначе skip — guardrail отклонит) → `ClanCouncil.advise(...)` c persona лидера (черты из профиля Wi 2.2, класс/уровень из движка).
3. **Исполнитель `execute()`**:
   - `war_declare{target}` → резолв имени в Clan → `ClanTable.getInstance().storeClanWars(a, b)` (движок: враг/атакер, броадкаст, ON_CLAN_WAR_START, запись clan_wars) + объявление: лог + событие `CLAN_WAR_STARTED` в нашей шине + клан-чат сообщение по шаблону («Клан X объявляет войну клану Y. Причина: <rationale LLM>») — шаблон + LLM-фраза (DoD).
   - `peace_offer{target}` → `deleteClanWars` + событие `CLAN_WAR_ENDED` + шаблон-объявление.
   - `revenge_focus/recruit_accept/budget_alloc/spot_claim/hold` → аудит уже пишет; семантика идёт через существующие слои (CLAN_WAR-враждебность §4.3 включается движком автоматически после storeClanWars).
4. **События**: `CLAN_WAR_STARTED`, `CLAN_WAR_ENDED` в BotEventType.
5. **Гейт**: `LLM_ENABLED=false` → триггер использует fallback-политику (мир/месть/набор), БЕЗ войны (§7.5 не даёт war_declare из fallback — задокументировано).

## Приёмочные критерии

- **AC1 (стенд, красный→зелёный `verify-war.sh`)**: бут с сидом+ключом; 12 мин: (a) ≥1 строка `council_decision` (любой вердикт); (b) при APPLIED war_declare — строка в `clan_wars` БД + событие + объявление в логе; (c) SEVERE=0.
- **AC2 (fallback-режим)**: бут БЕЗ ключа: council работает (FALLBACK-вердикты), сервер жив, войн нет.
- **AC3**: хирургичность (GameServer ≤1 строки), run_all базовая линия.

## Anti-scope
- FSM-стадии VENDETTA/ATTRITION поверх движка — отклонение: движковый цикл ClanWars уже покрывает declare/peace/ally; TDD-стадии дополняются во Фазе 5 (полировка), фиксируется в журнале.
- Наёмники, осады — Фаза 4.
