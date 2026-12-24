# Spectator · Техническая архитектура v1

Версия 1.0 · 2026-12-24. Реализация решений владельца от той же даты:
доступ — **LAN**, чтение мира — **файлы + БД**, код — **в этом же репо**
(`service/spectator/`), фронт — **vanilla-JS SPA без node-цепочки**
(принцип 5 SP-бэклога). Продукт — «Арена»: задачи в
`docs/backlog-spectator.md`, стратегия в `docs/spectator-strategy.md`.

## 1 · Форма одним абзацем

Один Python-сервис **spectator-core** (FastAPI + uvicorn, порт 8080,
LAN-bind) и один статический SPA **spectator-web**, который он же и
раздаёт. Ядро читает состояние мира из двух мест: файлы-артефакты,
которые движок уже пишет непрерывно (снапшот популяции, журнал решений,
рынок, дашборд-агрегаты), и world-БД через **read-only** MySQL-аккаунт.
Единственная запись в мир — узкий дар-канал v1 через request-файл,
тем же паттерном, каким l2admin уже общается с движком. Мир ничего
не знает о зрителе: никакого кода в движке ради «Арены» (принцип
«паразит не рулит» доведён до архитектуры).

## 2 · Принципы

1. **Только замороженные артефакты.** Читаем снапшот, JSONL-журналы и
   БД-агрегаты. Хвосты ротируемых stdout-логов — никогда (урок M48:
   «24ч» из 2-минутного окна). У каждой величины один источник:
   грейды — полосы LP_LEVEL_GRADES из движка, не наша таблица.
2. **Развязка через файлы.** Движок уже производит всё нужное как
   побочный продукт; ядро — потребитель, не партнёр. Обновление
   движка не ломает «Арену», пока жив формат артефактов.
3. **БД — read-only аккаунт.** Отдельный MySQL-юзер `arena_ro`
   (SELECT only) на `l2jmobiusinterlude_dev`; креды в `.env.local`
   рядом с остальными (gitignored, паттерн BOTAI_LLM_API_KEY).
4. **Сервис supervised, как все.** uvicorn под omp-супервизией как
   `arena`, рядом с `brain`, `gameserver`, `dashwatch`. Аптайм мира
   «по сессиям» — сервис живёт всегда, просто показывает «Эфир
   завершён» между сессиями.
5. **Скучный стек.** FastAPI + SQLite (продуктовые данные) +
   vanilla-JS + Python-сборка фронта. Ноль новых инфраструктур.

## 3 · Компоненты и потоки

```mermaid
flowchart LR
    subgraph game[Движок Living Worlds]
      GS[gameserver]
    end
    subgraph artifacts[Артефакты — движок пишет сам]
      SNAP[LivingPopulation.json<br/>снапшот: боты, экипировка, кланы, рынок]
      DEC[LivPopulation-decisions.jsonl<br/>решения: мечты, охоты, дары]
      DASH[BotAi-dashboard.json<br/>1s-агрегаты dashwatch M60]
    end
    subgraph db[world-БД · arena_ro read-only]
      STJ[bot_profile.stats_json<br/>ранг, статус, архетип, мечта]
      CHR[characters / items<br/>PvP-киллы, инвентарь]
    end
    subgraph core[spectator-core · FastAPI :8080]
      R[readers<br/>mtime-poll + tail]
      EV[events.py<br/>SP-R2 контракт]
      DM[domain: ladder·grades·dossier]
      CARDS[cards: окна·кэфы·резолвер]
      GFT[gifts: request-файл + капы]
      ST[(SQLite: юзеры·ставки·дары)]
      LLM[llm-клиент → brain_service :5000]
    end
    WEB[spectator-web · vanilla-JS SPA<br/>токены spectator-design.md]
    L2A[l2admin · админ-глаз]

    GS --> SNAP & DEC & DASH
    GS --> STJ & CHR
    SNAP & DEC & DASH --> R
    STJ & CHR --> R
    R --> EV & DM
    DM & EV --> CARDS
    WEB -->|HTTP :8080| core
    GFT -->|request-файл| GS
    L2A -.->|паттерн UI| WEB
```

| Читатель | Что читает | Как часто | Зачем |
|---|---|---|---|
| `readers/snapshot.py` | `dist/game/log/LivingPopulation.json` (mtime) | poll 10с | популяция, экипировка/сумка ботов, кланы (казна/цель/состав), рынок |
| `readers/dashboard.py` | `BotAi-dashboard.json` | poll 5с | лестница статусов, короны, kill24 — готовые агрегаты M60 |
| `readers/db.py` | MySQL `arena_ro`: `bot_profile.stats_json`, `characters` | poll 5с | пер-бот статус (M54–M58), боевой рекорд |
| `readers/decisions.py` | `decisions.jsonl` | tail по mtime | лента решений, события дара в мире |
| `readers/boot.py` | маркер бута в stdout | при старте + watch | `boot_id` для restart-семантики карт |

Частоты подобраны под приёмку SP-0 «лаг ≤ 60с» с запасом ×10.

## 4 · spectator-core: модули

```
service/spectator/
  run.py              # uvicorn вход, конфиг из .env.local
  arena/
    readers/          # snapshot, dashboard, db, decisions, boot
    domain/           # grades (полосы LP_LEVEL_GRADES), ladder, dossier
    events/           # контракт SP-R2: тип, субъект, объект, место, величина, boot_id
    cards/            # окна, шаблоны, генератор, кэфы, резолвер
    gifts/            # прожектор v1: request-файл, FIFO, капы
    llm/              # brain-клиент, кэш, бюджет
    store/            # SQLite-схема + миграции (sqlite3, без ORM-цепочки)
    api/              # FastAPI-роуты
  web/
    src/              # app.js, views/*.js, components/*.js (стиль l2admin)
    build.py          # concat+inline → dist/index.html, один запуск
  tests/              # pytest: readers на фикстурах, резолвер карт, капы даров
```

Домен не трогает I/O: `grades/ladder/dossier` — чистые функции поверх
уже прочитанных структур (паттерн FightFatigue/StatusRace из M-серий).
`events/` — единственное место, знающее формат журналов; всё выше
работает только с контрактом SP-R2.

## 5 · SQLite-схема (продуктовые данные)

| Таблица | Ключевые поля |
|---|---|
| `users` | login, pass_hash (argon2), created_at |
| `favorites` | user_id, bot_id, note, created_at |
| `ledger` | user_id, delta, reason, card_id, ts — вся валюта сквозная |
| `cards` | window, boot_id, template_ids, opened_at, closes_at, status |
| `card_answers` | card_id, user_id, question_id, choice, **odds_at_answer**, resolved, evidence |
| `gifts` | user_id, bot_id, kind, status, ts — аудит даров |
| `llm_cache` | key, text, ts — био/дайджесты платят один раз |

`odds_at_answer` — материализация решения №4 (начатая карта держит
старый кэф при сдвиге линии дара). `ledger` — append-only, любой баланс
выводим суммой: сезонный сброс (решение №3) — это вставка
компенсирующей записи, не DELETE.

## 6 · Карты предсказаний: конвейер

1. **Расписание окон** (2/6/12/24ч, дефолт зрителя 6+24) — генератор
   открывает окно только при живом `boot_id` (мир рестартнул — старое
   окно аннулируется целиком, входа не было, возвращать нечего).
2. **Снимок состояния на старте окна** — варианты вопросов из живого
   мира: сосед по грейду, казна клана к порогу, корона под угрозой.
   60–70% общих + 30–40% про любимцев (SP-2).
3. **Кэф вопроса** = 1 / наблюдаемая базовая доля шаблона (собираем
   по закрытым картам); «верняк» ×1.1–1.3, дерзкий ×3–5; суточный
   потолок на юзера (решение №6).
4. **Резолвер в конце окна** — только движковая правда через контракт
   событий; каждый верный ответ получает evidence-строку (тип,
   субъект, величина, номер эпизода); спорных выплат = 0 — ворота
   фазы 2.
5. **Линия даров** (решение №4): дар силы помечает бота — генератор
   новых карт занижает его кэфы; уже начатые ответы держат
   `odds_at_answer`.

## 7 · Дар-канал v1 «Прожектор»

Запись в мир — единственная, и она уже опробована l2admin:
**request-файл рядом со снапшотом** (`LivingPopulation-requests.json`,
движок читает его на тике, атомарная запись tmp+rename).

- сервис валидирует: кап 1/бот/2ч, баланс юзера, живой `boot_id`;
- пишет запрос в FIFO-очередь файла (никаких перезаписей чужих
  запросов — merge по правилу l2admin);
- движок поднимает его в LivingShouts — мир кричит «X избран
  зрителями», 0 игровой силы;
- событие возвращается в ленту через decisions-журнал — зритель видит,
  что мир «услышал».

Бафф-мост v2 (благословение, аренда клинка) — отдельная движковая
задача по M-протоколу, **только после доказанного спроса** на v1.

## 8 · LLM-слой (био, дни любимцев, дайджесты)

brain_service (`:5000`, supervised `brain`) уже живёт с большим
провайдером и 429-бэкоффом — «Арена» его второй клиент:

- триггеры event-driven: новое окно → дайджест мира; день любимца →
  при первом заходе юзера в окно; био → раз в жизни бота;
- `llm_cache`: один и тот же дайджест читают все юзеры бесплатно;
- бюджет: дневной потолок вызовов + экспоненциальный бэкофф
  (паттерн BOT-048/053); потолок исчерпан — секция деградирует в
  список событий без нарратива (правило userflow: секция без
  источника не рисуется, а не врёт).

## 9 · API v1 (все — JSON, auth — cookie-сессия)

| Метод | Путь | Что |
|---|---|---|
| GET | `/api/world` | свиток хроникёра + мини-лестница + тикер |
| GET | `/api/ladder?grade=B&sort=score` | места в грейде + «№ в мире» |
| GET | `/api/bots/{id}` | досье: 16 секций одним пейлоадом |
| GET | `/api/bots/{id}/history` | таймсерия ранга (нужен SP-R1) |
| GET | `/api/clans` · `/api/clans/{id}` | список + открытый клан |
| GET | `/api/events?since=&cursor=` | лента контракта SP-R2 |
| GET/POST | `/api/me` · `/api/me/favorites` | профиль, любимцы |
| GET | `/api/cards/current` | открытое окно: вопросы+кэфы |
| POST | `/api/cards/{id}/answers` | отправка карты одним заходом |
| GET | `/api/cards/{id}/result` | зачёт + evidence на каждый ответ |
| POST | `/api/gifts` | «Прожектор» (валидация капа → request-файл) |
| GET | `/api/health` | boot_id мира, лаг читателей, бюджет LLM |

SPA поллит `/api/world` и `/api/events` раз в 5–10с (live-pill), досье
и лестницу — по требованию. WebSocket — не v1: приёмка проходит
поллингом, «Эфир идёт» — состояние, а не транспорт.

## 10 · Развёртывание (dev-стенд)

1. `mysql: CREATE USER 'arena_ro'@'localhost' IDENTIFIED BY …;
   GRANT SELECT ON l2jmobiusinterlude_dev.* TO 'arena_ro'@'localhost';`
2. `.env.local` (gitignored): `ARENA_DB_URL`, `ARENA_DB_PASS`,
   `ARENA_SNAPSHOT_DIR`, `ARENA_PORT=8080`, `ARENA_LLM=http://localhost:5000`.
3. `python -m service.spectator.run` под omp-супервизией как `arena`
   (паттерн brain_service).
4. LAN-доступ: uvicorn bind `0.0.0.0`, macOS firewall — разрешить
   python; друзьям — `http://<lan-ip>:8080`.
5. Рантайм-папка `service/spectator/runtime/` (gitignored): продуктовая
   SQLite + `health.jsonl` (сэмплы и эпизоды — спецификация в
   `docs/spectator-testing.md` §5).
6. Фронт: `python service/spectator/web/build.py` → статику раздаёт
   FastAPI (`/` — SPA, `/assets/*`).

CI/гейты: код сервиса не в PMD-рачетах (не java), но проходит свой
pytest + smoke (страница в браузере) на каждый коммит — правило
приёмки №2 SP-бэклога.

## 11 · Non-goals v1

WebSocket-пуш · node-цепочка фронта · публичный туннель/HTTPS (LAN
решение №1) · мульти-мир · реальные деньги · бафф-мост v2 · push
уведомления · тёмная тема.

## 12 · Риски и ответы

| Риск | Ответ |
|---|---|
| Креды БД в конфиге | read-only юзер + `.env.local` (паттерн LLM-ключа) |
| Формат артефакта изменится при M-фиксах | `readers/` — единственная точка формата; контракт SP-R2 версионирован |
| Рост decisions.jsonl | tail по mtime + boot_id-водяные знаки; файл и так append-only |
| Конкурентная запись request-файла | атомарный tmp+rename + merge — паттерн доказан l2admin |
| LLM 429 | кэш + дневной бюджет + деградация в голый список событий |
| Мир в рестарте во время окна | boot_id в каждой карте: рестарт = аннулирование окна, спорных выплат нет |

## 13 · Связка с вехами

| Веха | Компоненты |
|---|---|
| SP-0 | skeleton, readers, domain, api read-часть, SPA-оболочка (7 вьюх из visual-прототипа) |
| SP-1 | auth, favorites, ledger, llm-клиент, «день любимца» |
| SP-R1 | движковый хук таймсерии ранга → `/api/bots/{id}/history` |
| SP-R2 | `events/` контракт — критический путь карт и ленты |
| SP-2 | cards: окна, генератор, кэфы, резолвер |
| SP-3 | season clock + снапшоты сезонов (SP-R4) |
| SP-4 | gifts: прожектор → request-файл; бафф-мост — отдельная M-задача |
