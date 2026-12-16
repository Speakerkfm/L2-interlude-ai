# Wi 3.1 — LLM Gateway (glm-4.5-flash)

**Статус:** SPEC (self-approved под делегацией владельца 2026-12-16, «9 часов автономии»).
**Источники:** TDD §5.3 (вне тик-пула), §7.3 (формат вызова), §7.6 (экономия токенов), §7.7 (запреты); решение владельца: модель `glm-4.5-flash`, base_url `https://open.bigmodel.cn/api/paas/v4`.

## Цель

Единая точка всех LLM-вызовов BotAi: асинхронный клиент с кэшем, суточным бюджетом, журналом `llm_call_log` и деградацией. Никакой другой код BotAi не ходит в сеть к LLM (§7.7).

## Архитектура

Пакет `com/livingworlds/botai/llm/` (game-free, тестируется харнессом):

- **`LlmGateway`** — единственный публичный вход.
  - `CompletableFuture<LlmReply> ask(LlmRequest req)` — POST `{base}/chat/completions`, OpenAI-совместимый формат (bigmodel v4).
  - Собственный `ExecutorService` (2 потока, §5.3): тики никогда не ждут сеть.
  - Таймаут запроса 20 с (конфиг), одно повторение при 5xx/сети.
  - Ключ: env `BOTAI_LLM_API_KEY` → ini `llmApiKey` (по умолчанию пусто). Ключ никогда не попадает в исключения/логи (маскирование в `toString` и в ошибках клиента).
- **`LlmCache`** — кэш ответов по SHA-256(`system+persona+brief`), TTL 30 мин (конфиг), in-memory, потокобезопасный, кап 512 записей.
- **`TokenBudget`** — суточный кап токенов (конфиг, дефолт 200k): 80% → warning-лог, 100% → `ask` возвращает fallback-объект без сети (деградация §7.6). Сброс в полночь по UTC.
- **`LlmReply`** — record `{content, tokensPrompt, tokensCompletion, cached, degraded}`.
- **`LlmRequest`** — record `{system, persona, brief, maxTokens}`; собирает messages[] для API.
- **DAO `LlmCallDao`** — пишет `llm_call_log(ts, purpose, model, tokens_prompt, tokens_completion, cache_hit, degraded, ok, decision)` через инжектируемый `Supplier<Connection>` (паттерн Wi 2.1). Ошибка записи лога НИКОГДА не валит вызов.

## Конфиг (Прил. E)

`llmEnabled=False`, `llmBaseUrl`, `llmModel=glm-4.5-flash`, `llmApiKey=""` (env-переопределение `BOTAI_LLM_API_KEY`), `llmTimeoutMs=20000`, `llmCacheTtlSec=1800`, `llmDailyTokenBudget=200000`, `llmExecutorThreads=2`.

## Приёмочные критерии

- **AC1 (юнит, красный):** харнесс `LlmGatewayTest` на `com.sun.net.httpserver` (fake-сервер):
  1. `ask()` шлёт POST с `Authorization: Bearer <key>`, `model=glm-4.5-flash`, `messages[]` = system+persona+brief; ответ парсится в `LlmReply` (content+токены).
  2. Идентичный второй вызов — `cached=true`, fake-сервер видит ОДИН запрос.
  3. TTL истёк — второй запрос уходит.
  4. Бюджет исчерпан — `degraded=true`, сеть не трогается.
  5. 500-ка дважды — fallback-ответ `degraded=true`, исключение наружу не летит.
  6. Ключ не встречается ни в одном логе/исключении (греп stderr харнесса).
  7. `llm_call_log` получил строки обо всех вызовах (ok/кэш/деградация).
- **AC2:** `ask()` выполняется на executor'е: `CompletableFuture` завершается позже вызова, тик-поток не блокируется (замер в харнессе: основной поток ждёт < 50 мс).
- **AC3 (live-smoke, ~1 цент):** один реальный вызов к bigmodel с env-ключом: промпт §7.3-структуры, `max_tokens=200`; ответ содержит JSON с `action` из меню; токены ≈ заявленные; строка в `llm_call_log`. Пропускается без env-ключа (SKIP с пометкой, не FAIL).
- **AC4:** инвариант хирургичности: только `botai/**` + `GameServer` ≤ 1 строка; run_all на базовой линии.

## Отсрочки (явные)

- Prompt-строитель совета клана (persona/brief сборка из мира) — Wi 3.3; здесь формат фиксируется запросом-рекордом.
- Токен-подсчёт ответа при `usage`-отсутствии — приближение `content.length()/4`.
- Ретрай-политика: одно повторение, без экспоненты (скучно = правильно).
