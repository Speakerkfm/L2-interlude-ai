# BotAI dashboard (owner observability)

Регенерация страницы из живых данных стенда:

```bash
python3 scripts/gen-dashboard.py && open docs/dashboard/index.html
```

Источники: dev-схема (war_event, clan_wars, council_decision, llm_call_log,
bot_grudge, war_chest) + журналы BotAi-director.jsonl / BotAi-ticks.txt.
Страница самодостаточна (без внешних запросов); admin-only — не публикуйте
её игрокам. Живая лента «Хроника мира» (≤1 с, --watch) — Wi 5.5.
