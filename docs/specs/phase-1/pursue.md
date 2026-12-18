# Wi [PHASE-1.6] pursue
**Фаза/эпик:** Фаза 1 — Тик-ядро + L0/L1 · эпик «Погоня за целью»
**Зависимости:** Wi 1.3 (L1-цель), Wi 1.4 (intended target), Wi 1.5 (overkill/next-target)
**Статус:** на гейт владельцу (вместе с ревью Wi 1.5).

**Цель:** цель вышла из knownlist → `PURSUE`: движение к последней видимой позиции не дольше `pursuitMaxSec` (дефолт 10 с), затем разрыв («потерял, как игрок») и переключение на следующую цель по скорингу (§9.8.2, Прил. E).

**Контекст:** L1-скан даёт `bestTarget` из knownlist; когда цель исчезает из видимости, скан вернёт другую цель или пусто — сейчас бот просто теряет цель мгновенно (hostileNearby=false → PATROL), что нечеловечно; движение — `setIntention(MOVE_TO)` + гео; `pursuitMaxSec=10` уже в BotAiConfig/ini.

**Дизайн-решения:**
- **FSM-состояние PURSUE не вводится** (в §4.2 его нет среди 14): погоня = поведение адаптера при потере: `hostileNearby=false` + есть «свежая» последняя позиция цели → адаптер держит движение к ней до таймаута; FSM остаётся в ENGAGE/FOCUS_FIRE по флагу стимула `pursuing=true` (миксин к билдеру), либо — проще и честнее к таблице §4.2 — адаптер НЕ врёт стимулу: hostileNearby гаснет, FSM уходит в PATROL, а ПАТРУЛЬ исполняет движение к последней позиции. Выбор: **первый** (стимул `pursuing`), потому что DoD-поведение «догнать и продолжить бой» требует боевой контекст (зелья/кайт), а PATROL = PvE-дефер. Добавить поле `pursuing` в CombatStimulus (не меняя таблицу переходов: pursuing влияет только на действия — трактуется как hostileNearby-эквивалент вExecutor'е, FSM-гварды уже покрыты);
- **Game-free ядро:** `layers/Pursuit` — чистое: `boolean alive(startedAtMs, now, maxSec)` + `int[] lastSeen` хранение в адаптере; решение «продолжать/разорвать/переключиться» = чистая функция `Pursuit.decide(targetVisible, pursuing, elapsedMs, maxSec)` → CONTINUE/BREAK;
- **Адаптер:** при скане: цель видна → `_lastSeenPos/_lastSeenAt` обновляются; цель исчезла, была недавно, elapsed < maxSec → движение к `_lastSeenPos`, стимул pursuing=true (intended target сохраняется); elapsed ≥ maxSec → BREAK: intended=0, если есть другая цель — L1 уже вернул её следующим сканом; лог INFO один раз на погоню («BotAi pursue: bot=X lost target, chasing/broke off»);
- **Наблюдаемость:** счётчик PURSUE-погонь/разрывов в экспорт-лог ассиста (строка share).

**Anti-scope:** зигзаг-обман при погоне (§13 маскировка — Фаза 2), PRESENCE/интел (A2), масс-погоня партией (лидер-механика Фазы 2).

**Критерии приёмки (проверяемые):**
1. Красный до: `tests/java/PursuitTest` не компилируется; `scripts/verify-pursue.sh` падает.
2. `PursuitTest`: decide-матрица (видима → CONTINUE-видимость; не видима + elapsed<max → CONTINUE-погоня; elapsed=max → BREAK; не видима и не было погони → BREAK-мгновенно); границы (ровно maxSec); null/отрицательные времена; alive() согласован с decide.
3. Стенд: ASSIST-смоук 10 мин: синтетика чередует «цель исчезла» (каждая 3-я партия: цель видима только в чётные L1-тики) → в логе ≥1 «BotAi pursue» строка и ≥1 разрыв; доля фокуса не деградирует (<0.8 = FAIL); 0 SEVERE/FATAL.
4. Инвариант: java diff = botai/** + GameServer ≤1; master-флаги False; run_all базлайн.

**Тест-план:** acceptance: `scripts/verify-pursue.sh`; unit: PursuitTest (run_all).

**Оценка:** Pursuit ~70, стимул-поле ~10, адаптер ~90, синтетика ~20, харнесс ~120, verify ~100.
