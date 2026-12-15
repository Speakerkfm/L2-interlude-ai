# Wi [PHASE-0.6] botai-skeleton
**Фаза/эпик:** Фаза 0 — Аудит кодовой базы и стенд · эпик «Скелет надстройки»
**Зависимости:** Wi 0.2 (рецепт BotAiConfig в карте §8)
**Цель:** скелет пакетов `botai` (§3.4) с `BotAiConfig`, загружаемым из серверного конфига, при нулевом изменении поведения существующих ботов (одной фразой).

**Контекст:** паттерн конфига — карта §8: публичные static-поля + `load(baseConfigPath)` через `ConfigReader`, вызов из `ConfigLoader.init` (config/ConfigLoader.java:116); ini лежит в `dist/game/config/Custom/`. Сервер собирается ant (Wi 0.1). Тестовая конвенция сборки — main()-харнессы `tests/java/` + списки `PROD_SOURCES`/`JAVA_MAIN_CLASSES` в `tests/run_all.sh` (карта §13).

**Дизайн-решения:**
- пакеты (§3.4): `com/livingworlds/botai/{kernel,layers,mind,director,social,economy,llm,persistence,observe,config}`; в каждом — `package-info.java` с javadoc-назначением (документация, не код-заглушка); классы появляются в своих фазах;
- `BotAiConfig` (в `config/`): все константы Прил. E (E.1–E.9, ~110 ключей) — имена полей из Прил. E (camelCase), дефолты — из документа; `load(String baseConfigPath)` читает `Custom/BotAi.ini` через `ConfigReader`; одна строка регистрации в `ConfigLoader.init`;
- `dist/game/config/Custom/BotAi.ini`: все ключи с дефолтами и комментариями-ссылками на § документа;
- приёмочный тест — Java main-харнесс `tests/java/BotAiConfigTest.java` (конвенция сборки): загружает конфиг, ассертит репрезентативный срез значений по разделам E.1–E.9 (число проверяемых ключей ≥ 30, минимум 3 на раздел) и переопределение значения из ini; добавляется в `PROD_SOURCES`/`JAVA_MAIN_CLASSES`;
- `scripts/verify-botai.sh`: (1) ant build зелёный; (2) харнесс зелёный; (3) бут-проба стенда с BotAi.ini (маркер готовности, нет SEVERE/FATAL, как в Wi 0.1).

**Anti-scope:** никакой логики в пакетах (только конфиг и package-info); не трогаем livingpop/Phantom-менеджеры; не подключаем BotAiConfig ни к одному потребителю; L3/LLM не начинается.

**Критерии приёмки (проверяемые):**
1. Красный до: харнесс не компилируется (класса BotAiConfig нет), verify-botai.sh падает.
2. Зелёный после: verify-botai.sh 3/3 (build, харнесс ≥30 ассертов, boot-проба).
3. Полный реестр Прил. E присутствует в BotAiConfig и BotAi.ini (число ключей совпадает между классом и ini; сверка скриптом).
4. Ноль изменений поведения: `git diff main -- <server>/java` содержит только ConfigLoader.init (+1 строка) и новые файлы `com/livingworlds/botai/**`; бут-лог не содержит строк BotAi кроме факта загрузки конфига.
5. Регресс: `tests/run_all.sh` (эталонная команда из карты §13) — те же результаты, что в Wi 0.3 (только известные pre-existing FAIL).

**Тест-план:** acceptance: `scripts/verify-botai.sh` + харнесс в run_all; unit: харнесс и есть unit-проверка значений; soak: н/п (нет поведения).

**Оценка:** ~110 полей конфига + ini ~180 строк + package-info ×10 + харнесс ~60 + verify ~70.
