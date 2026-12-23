# AGENTS.md — обязательные правила для агентов в этом проекте

Living Worlds: ИИ-кланы и правдоподобный PvP для L2J Mobius CT_0 Interlude.
Ветка `quality/regression-gates` держит гейты качества — их прохождение
**обязательное условие завершения любой работы с кодом**.

## Обязательные гейты (не обсуждаются)

Любое изменение, затрагивающее `java/com/livingworlds/botai/`, `quality/`,
`scripts/quality-*`, `scripts/hooks/` или `tests/`, завершается прогоном:

```bash
scripts/quality-check.sh                                # PMD-рачет: exit 0 обязателен
bash "L2J_Mobius_CT_0_Interlude github/tests/run_all.sh"  # регрессия: exit 0 обязателен
```

Правила рачета:
- Пер-правило счётчики и суммарная сложность могут **только убывать**.
- `--update-baseline` — только после реальной уборки и только вниз.
  Запрещено обновлять базу, чтобы «продавить» красный прогон.
- Новая регрессия = красный гейт = работа не завершена. Фикси, не обходи.

## Хуки (механическая защита)

- `pre-commit`: PMD-рачет по gated-путям (ставится: `git config core.hooksPath scripts/hooks`).
- `pre-push`: полный `tests/run_all.sh`.
- Обход только осознанно: `--no-verify` (CI всё равно проверит: `code-quality.yml`,
  `botai-regression.yml`).

## Контракт для субагентов

Каждый task-контекст, включающий правки кода, обязан содержать строку:
«Перед ответом прогони scripts/quality-check.sh и tests/run_all.sh; оба должны
быть зелёными». Скауты (read-only) гейты не запускают.

## Карта документов (что читать агенту)

- `l2-livingworlds-pvp-ai-bots-tdd.md` — нормативный ТТД: §разделы и Wi-номера,
  на которые ссылаются комментарии в коде. Не удалять.
- `docs/specs/` — спецификации фаз 0–5 и soak-отчёты; вторичный источник по дизайну.
- `docs/botai-features.md` — **фактическое** состояние всех фич (инвентаризация,
  live-верификации, открытые риски). При расхождении с ТТД верить этому файлу.
- `docs/backlog.md` — единый вход проблем и идей (BOT-YYYY-NNN).
- `agent-journal.md` — архив, заморожен 2026-12-18. Не источник текущего состояния.

## Среда

- JDK: `/opt/homebrew/opt/openjdk@25` (скрипты сами его подставляют).
- Один раз на машину: `scripts/quality-setup.sh` (PMD 7.30 + JaCoCo, ~135MB) и
  `scripts/dev-build.sh` (engine-классы для aux-classpath PMD).
- Стенд: `scripts/dev-run.sh`; сервер под супервизией `gameserver`, дашборд `dashwatch`.
