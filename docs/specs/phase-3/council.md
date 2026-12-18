# Wi 3.3 — Council: LLM-совет клана с guardrails и fallback (§7.2–7.5)

**Статус:** SPEC (self-approved, делегация 9ч).

## Состав (game-free ядро + тонкая проводка)

1. **`mind/CouncilDecision`** — разбор ответа LLM в `{action, params, confidence, rationale}` (выдержка markdown-фенсы, первый JSON-объект в строке).
2. **`mind/Guardrails`** — детерминированный вето-слой §7.4, по порядку:
   whitelist меню → предусловия (members ≥ `MIN_WAR_MEMBERS`(15), казна ≥ `WAR_RESERVE`, нет активной войны с target, клановый уровень ≥ 3, казна ≥ суммы budget_alloc, слоты альянса ≤ 2) → confidence ≥ 0.5 → идемпотентность (то же действие на тот же target в TENSE/DECLARED не дублируется). Возврат: `{verdict: APPLIED|REJECTED|FALLBACK, reason}`.
3. **`social/CouncilLedger`** — кулдауны точек (§7.2: WAR_REVIEW 2ч, POST_BATTLE 30м, DIPLOMACY 15м, ALLIANCE 6ч, BUDGET 1ч, RECRUIT 10м), ≤ `COUNCIL_MAX_PER_DAY`(8)/клан, серия из 2 некорректных ответов → следующий цикл принудительный fallback. Часы инъектируются (тесты).
4. **`social/FallbackPolicy`** (§7.5, детерминированная): grudge-сумма к врагу > `WAR_DECLARE_THRESHOLD` → `revenge_focus` на топ-обидчика; активная война + убытки за сутки > `attritionPeaceThreshold` → `peace_offer`; members < 15 → `recruit_accept`; иначе `hold`.
5. **`social/ClanCouncil`** — оркестратор: ledger-гейт → (fallback-режим? fallback : LlmGateway.ask) → parse → guardrails → аудит в `council_decision` (все вердикты) → результат. Исполнение действия (war_declare → движковый `ClanWars.declare`) — тонкая проводка в BotAiBootstrap, НЕ в этом Wi (Wi 3.4 подключит к FSM/движку; здесь результат = структурированное решение).

## Приёмочные критерии

- **AC1 (красный, `CouncilTest`):** parse (валидный JSON с фенсами и без), whitelist-отклонение, предусловия (4 случая), confidence<0.5 → FALLBACK, идемпотентность, fallback-политика (3 ветки), ledger (дневной кап, кулдаун точки, streak→fallback).
- **AC2:** совет с fake-LLM (LlmGatewayTest-сервер): полный конвейер ask→parse→guardrail→аудит-строка; отклонённое решение пишет reject_reason.
- **AC3:** хирургичность; run_all базовая линия.

## Anti-scope

- Исполнение действий движком и war FSM — Wi 3.4.
- Лидеры/назначения — движок уже управляет (`ClanRules`); council только подтверждает (RECRUIT_REVIEW в меню).
