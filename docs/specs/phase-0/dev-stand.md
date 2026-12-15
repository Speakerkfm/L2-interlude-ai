# Wi [PHASE-0.1] dev-stand
**Фаза/эпик:** Фаза 0 — Аудит кодовой базы и стенд · эпик «Стенд»
**Зависимости:** нет (первый Wi фазы)
**Цель:** воспроизводимо собираемый и запускаемый dev-стенд сервера на этой машине (одной фразой).

**Контекст:** исходники в `L2J_Mobius_CT_0_Interlude github/` (ant, build.xml, source/target 25). Окружение: Apache Ant 1.10.18, MariaDB на localhost:3306 (прод-схема `l2jmobiusinterlude` существует и её не трогаем), Homebrew `openjdk@25` (системной JRE нет — только JAVA_HOME), geodata 549 МБ в `dist/game/data/geodata`. Конфиг БД: `dist/game/config/Database.ini`.

**Дизайн-решения:**
- отдельная dev-схема `l2jmobiusinterlude_dev` (решение владельца); установка через штатный `dist/db_installer` с переключением Database.ini на dev-схему;
- скрипты стенда в корне репо, `scripts/dev-*.sh` — не трогаем `dist/` и `java/`:
  - `scripts/dev-build.sh` — ant compile/jar с JAVA_HOME=/opt/homebrew/opt/openjdk@25;
  - `scripts/dev-db-install.sh` — развёртывание dev-схемы через db_installer (идемпотентно к уже созданной);
  - `scripts/dev-run.sh` — запуск gameserver в фоне с логом в `logs/dev-stand/`;
  - `scripts/verify-stand.sh` — приёмочный прогон (см. тест-план);
- ветка `feature/phase-0-audit` от `main`; первый коммит — сам TDD-документ и журнал (не код поведения);
- LoginServer поднимаем только если gameserver без него не букается (выясняется экспериментально).

**Anti-scope:** ноль правок в `java/`, `dist/` (кроме Database.ini на dev-схему — и то через отдельную копию, если штатный загрузчик не позволяет переменные окружения); не настраиваем популяцию ботов; не ставим LLM; не чиним существующие тесты.

**Критерии приёмки (проверяемые):**
1. `scripts/dev-build.sh` завершается 0, jar собирается.
2. `scripts/dev-db-install.sh` создаёт dev-схему: `mysql -e "SHOW TABLES FROM l2jmobiusinterlude_dev"` > 30 таблиц; прод-схема не изменена.
3. `scripts/dev-run.sh` поднимает gameserver: в логе есть маркер готовности (уточняется по коду GameServer.java, ожидаемо «GameServer Started»/регистрация на логине), за первые ~120 с бута нет строк `SEVERE`/`FATAL`, процесс жив.
4. `scripts/verify-stand.sh` возвращает 0 на полном стенде и воспроизводим (повторный запуск не ломает конфиг).
5. `git status` на ветке: изменения только добавленные скрипты/доки (+ Database.ini dev-копия при необходимости); `git diff main -- java/ dist/game/data` пуст.

**Тест-план:** acceptance: `scripts/verify-stand.sh` (красный до реализации — нет схемы/скриптов/сборки, прикладываю вывод); unit: н/п (инфраструктурный Wi, Java-кода нет); soak: н/п (1-часовой soak — Wi 0.7).

**Оценка:** ~150 строк скриптов + документация запуска в codebase-map (раздел «Стенд», дополнится в Wi 0.2).
