# Wi 2.3 grudges-legality — полн. фильтр враждебности + обиды в бою

- **Спека:** self-approved (делегация 2026-12-16). **TDD:** §4.3 (легальность), §6.2 (обиды/decay), §15 Фаза 2 п.3–4.
- **Опора:** Wi 2.1 GrudgeDao; L1-скан адаптера (Wi 1.3).

## Что строим

1. `layers/HostilityClassifier` — чистая функция источников → (HostilityReason, grudgeBoost):
   приоритет AMBUSH > GRUDGE > CLAN_WAR > SPOT_CONTEST > FLAGGED_PK; любая причина легальна;
   grudgeBoost = сумма severity открытых обид на цель (кап 5) — буст к скорингу §4.3.
2. `mind/GrudgeService` — кэш жертв: при attach бота грузит openFor(botId) (плюс подписка на события DEATH: жертва получает обиду на убийцу-игрока/бота, decay 7 дней, severity по контексту: групповое убийство ×2). Пишет через GrudgeDao, батч-флеш не нужен (редкие события).
3. Адаптер L1-скан: classifyHostility() теперь (a) clan war, (b) grudge cache, (c) spot contest — тот же спот-ключ зоны и конкуренция партий, (d) pvp flag, (e) karma>0 → FLAGGED_PK. GrudgeBoost добавляется в TargetFacts (новое поле grudge, вес = §4.3 weightHostility? — по формуле score уже есть вес hostility; буст множит его: `1 + grudge*0.2`).
4. Событие DEATH в шине → GrudgeService.recordKill(victim, killer, spot, group) (Wi 1.7 шина уже публикует DEATH).

## AC

- `HostilityClassifierTest`: приоритеты, grudgeBoost кап, ноль источников → NONE.
- `GrudgeFlowTest` (DB, dev-схема): recordKill создаёт обиду; settle по мести (цель убита обиженным) — Wi 2.4 добьёт; тут: создание + чтение кэшем.
- verify-grudges.sh: юниты + 10-мин смоук: в ASSIST-режиме журнал содержит DEATH-события → в БД растут bot_grudge строки; легальность по обиде видна в логе первого скана (`BotAi L1:` строка расширяется reason-гистограммой).
- Surgical + конфиги + флаг.

## Границы

- Месть как поведение — Wi 2.4+ (тут только легальность и буст).
- AMBUSH-источник приходит с Wi 2.5 (enum уже есть).
