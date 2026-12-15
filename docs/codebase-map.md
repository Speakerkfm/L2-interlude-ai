# Карта кодовой базы Living Worlds (Фаза 0, Wi 0.2)

Назначение: связать рабочие имена TDD (`FakePlayer`, `BehaviorKernel`, `ClanCouncil`…) с реальными классами сборки. Правило §0.1 п.2: при расхождении побеждает код. Проверка: `scripts/verify-map.sh` (каждый упомянутый файл существует).

Пути в карте: от корня сервера `L2J_Mobius_CT_0_Interlude github/`.

---

## 0. Главный архитектурный факт: два стека ботов и hot/cold-модель

В сборке **нет** класса `FakePlayer`-персонажа и нет единого реестра «500 ботов в мире». Есть два сосуществующих стека:

1. **Живая популяция (основной, модуль `living-population`)** — двухслойная симуляция:
   - **cold-слой**: `java/org/l2jmobius/gameserver/livingpop/ColdBot.java` — обычный Java-объект (не `Player`): уровень, exp, адена, зона/спот, гир, шоты, партия, квесты, отношения. В мире НЕ присутствует. 500 ботов = 500 строк `living_population_bots`.
   - **hot-слой**: при приближении живого игрока (радиус `HandoffActivationRadius = 3000`) cold-бот материализуется в **реального clientless-`Player`** и дематериализуется обратно. Мост: `java/org/l2jmobius/gameserver/livingpop/HotColdHandoff.java`; создание тела: `PhantomManager.spawnLivingPopulationPhantom(...)` → `PhantomCharacterFactory.createAndSpawn(...)` + `enterWorld(...)` (offlinePlay=true, без GameClient).
   - Симуляция тикает «догоняющим» резолвером (30 с sim-времени, батчами по 128), а не per-bot тиками.
2. **Phantom/FakePlayer-оверлей (старый, из Mobius)** — `managers/PhantomManager.java` + драйверы (`PhantomHunterDriver`, `PhantomPvpDriver`, …), городские NPC-фейки (`FakePlayerBehaviorManager`), олимпиада, бадди. Обслуживает и hot-тела живой популяции (`PhantomManager.livingPopulationPhantoms()` → `Map<Long, Player>`).

**Следствие для TDD (решение владельца требуется в Фазе 1):** L0/L1-бой BehaviorKernel применим только к **hot**-ботам (реальные `Player`); cold-боты «дерутся» статистически (`ZoneCombat`, `SpotDisputes`, `PvpReferee`). Массовые PvP TDD (10+ участников) требуют либо принудительной материализации (есть `HandoffMaxHotBots`/`HandoffAllHot` в module.ini, дефолт 0/False — без лимита, по близости), либо холодной модели боя. Осад не трогаем (§9.3 TDD).

## 1. Сущность бота и спавн-пайплайн

| Что | Где |
|---|---|
| Cold-бот (данные/симуляция) | `java/org/l2jmobius/gameserver/livingpop/ColdBot.java` |
| Менеджер популяции (синглтон) | `java/org/l2jmobius/gameserver/livingpop/LivingPopulationManager.java` (~9600 строк): `start(LivingPopulationConfig, TravelConfig)`, `seed(now)` (волны рождений `BirthBatch`/`BirthIntervalMinutes`), `botById(long)`, `hotBots()` |
| Материализация hot-тела | `java/org/l2jmobius/gameserver/managers/PhantomManager.java:1674/1680` `spawnLivingPopulationPhantom(long livingBotId, int existingCharId, …)`; фабрика `java/org/l2jmobius/gameserver/managers/PhantomCharacterFactory.java` (`createAndSpawn`, `enterWorld`) |
| Hot/cold-мост | `java/org/l2jmobius/gameserver/livingpop/HotColdHandoff.java` (+ `HandoffPolicy.java`: stuck-лестница HOP→ESCAPE); hot-тела: `PhantomManager.livingPopulationPhantoms()` |
| Загрузчик модуля | `dist/game/modules/living-population/scripts/LivingPopulationModule.java` (`onEnable(ModuleContext)` читает module.ini → `manager.start(...)`; `ON_SERVER_START` → `serverStarted()`) |
| Кастомные боты игроков | `java/org/l2jmobius/gameserver/livingpop/CustomBots.java` (Design, план рождений) |
| Персистентность | таблицы `living_population_bots`, `living_town_listings` (DDL `dist/game/modules/living-population/sql/install.sql`); DAO `java/org/l2jmobius/gameserver/livingpop/ColdBotDao.java`, `TownStockDao.java`; тела — реальные строки `characters`/`items` (`Player.create`/`Player.load`) |
| Конфиг популяции | `dist/game/modules/living-population/config/module.ini` (1266 строк): `Enabled`, `PopulationSize=500`, `BirthBatch=10`, `BirthIntervalMinutes=20`, `ColdResolveIntervalSeconds=30`, `ColdResolveBatch=128`, `SimSpeed`, `DirectorEnabled`, `EconomyEnabled`, `TravelEnabled`, `ZonesFile`, `Handoff*`, `SpotDisputes=True`, `HotStuckSeconds=180` |
| Зоны/споты | `java/org/l2jmobius/gameserver/livingpop/ZoneCatalog.java` + `dist/game/modules/living-population/data/zones.xml` (для Wi 0.4) |

Архетипы Idlers/Runners/Hunters/Shops из §1.1 TDD как классы НЕ найдены — поведение возникает из activity/целей и директора (см. §7).

## 2. AI-таски бота (что тикает)

Тики hot-ботов — в `managers/PhantomManager.java:3154-3162` (`startSupervising()`, старт из `GameServer.java:318`), все через `org.l2jmobius.commons.threads.ThreadPool.scheduleAtFixedRate`:

| Задача | Метод | Период |
|---|---|---|
| supervise (жизненный цикл) | `PhantomManager.supervise` | 5000 мс |
| mageCombat (бой магов PvE) | `PhantomHunterDriver.mageCombat` | 1000 мс |
| assignTargets (клейм/деконфликт целей) | `PhantomManager.assignTargets` | 1000 мс |
| pvpCombat (каскад PvP) | `PhantomPvpDriver.pvpCombat` | 1000 мс |
| livingSelfHeal | `PhantomManager.livingSelfHeal` | 1000 мс |

Прочие тикеры: `PhantomPartyManager.tick` 1000 мс; `PhantomBuddyManager.tick` 1000 мс; `PhantomOlympiadManager.tick` 1000 мс; `FakePlayerBehaviorManager` discover 30000 / tick 3000 мс; `FakePlayerChatManager` chat-очередь. Нативные (общие с игроками): `taskmanagers/AutoPlayTaskManager.java` 700 мс пулами по 200, `taskmanagers/AutoUseTaskManager.java` 300 мс, `taskmanagers/MovementTaskManager.java` 50 мс игроки / 100 мс существа, `taskmanagers/PvpFlagTaskManager.java` (флаг), `taskmanagers/CreatureSeeTaskManager.java` 1000 мс (`updateSeenCreatures`).

Cold-слой — отдельный `ScheduledExecutorService` в `java/org/l2jmobius/gameserver/livingpop/LivingPopulationLifecycle.java:825-923`: резолвер-луп 30 с, snapshot 5 с, relation tick 10 с, trade-desk 30 с, handoff-скан, move tick 500 мс (`MOVE_TICK_MS`), floor guard 5000 мс.

**Точка регистрации нового шедулера BehaviorKernel:** либо свой `ScheduledExecutorService` по образцу `LivingPopulationLifecycle.schedule` (изолированно от ThreadPool — рекомендую), либо `ThreadPool.scheduleAtFixedRate` по образцу `startSupervising`. Перебор ботов: hot — `PhantomManager.livingPopulationPhantoms()`/`_phantoms.values()`, cold — проходы резолвера.

## 3. Видимость (аналог knownlist)

Классической KnownList-системы **нет**. Видимость — регионы мира: `java/org/l2jmobius/gameserver/model/World.java` (сетка `WorldRegion`, `SHIFT_BY=11` → регионы 2048 юнитов): `forEachVisibleObject(obj, clazz, consumer)`, `forEachVisibleObjectInRange(obj, clazz, range, consumer)`. «Кого видит Player» = эти вызовы (используются по всему `model/actor/Player.java`).

AI-видимость: `java/org/l2jmobius/gameserver/model/actor/Creature.java` `_seenCreatures` + `updateSeenCreatures()` (вызывается `CreatureSeeTaskManager` раз в 1 с), радиус `_seenCreatureRange = PlayerConfig.ALT_PARTY_RANGE` (у NPC — aggro range); событие `ON_CREATURE_SEE`. Локальный чат: `SAY_RANGE = 1250` (`FakePlayerChatManager`).

Для §9.8 TDD: проблема «километровые зоны — партии не видят друг друга» реальна именно из-за регионов/радиусов; PresenceRegistry будет строиться поверх `World` (hot) и `ZoneCatalog` (cold).

## 4. События смерти/убийства и шина событий

Существующая шина: `java/org/l2jmobius/gameserver/model/events/EventDispatcher.java` + `EventType.java` (94 типа). Ключевые для SocialGraph/WorldEventBus:

| Событие | Тип | Где публикуется |
|---|---|---|
| Смерть любого существа | `ON_CREATURE_DEATH` | `model/actor/Creature.java` `doDie` (:2558) |
| PvP/PK-килл | `ON_PLAYER_PVP_KILL` | `model/actor/Player.java` `doDie` (:5246) |
| Карма/PK/PvP-счёт | `ON_PLAYER_KARMA_CHANGED` / `ON_PLAYER_PK_CHANGED` / `ON_PLAYER_PVP_CHANGED` | `model/actor/Player.java` |
| Увидел существо | `ON_CREATURE_SEE` | `model/actor/Creature.java` `updateSeenCreatures` |
| Кланы: создание/вступление/выход/лидер/уровень | `ON_PLAYER_CLAN_CREATE/JOIN/LEFT/LEADER_CHANGE/LEVELUP` | `model/clan/Clan.java`, пакеты |
| Войны кланов | `ON_CLAN_WAR_START` / `ON_CLAN_WAR_FINISH` | клановые пакеты/ClanTable |
| Чат игрока | `ON_PLAYER_CHAT` | сеть |
| Старт сервера | `ON_SERVER_START` | модульная система |

Подписка: `EventDispatcher.getInstance().notifyEvent(event, container)` у источника; слушатели через `ListenersContainer`/`ListenerRegisterType` (см. использование в `dist/game/modules/living-population/scripts/LivingPopulationModule.java:462` — `context.events().onGlobal(EventType.ON_SERVER_START, …)`).

**Точка для WorldEventBus TDD:** подписки на `ON_CREATURE_DEATH`, `ON_PLAYER_PVP_KILL`, `ON_CLAN_WAR_*` и публикация в собственный кольцевой буфер (§14.4 TDD). Существующего ринг-буфера/ленты нет — только `SimExport` (JSONL-файлы, см. §9 карты).

## 5. Партии

| Что | Где |
|---|---|
| Мозг партии hot-ботов | `java/org/l2jmobius/gameserver/managers/PhantomPartyManager.java` (tick 1000 мс; роли `PartyRole`: TANK, HEALER, SINGER, DANCER, ARCHER, NUKER, DAGGER, WARRIOR…; маппинг `PhantomManager.roleForClass`) |
| Движение партии | `managers/PhantomPartyMovement.java` (следование, слоты через `GeoEngine.getValidLocation`, camp-якоря, каст-позиционирование, peel/kite) |
| Поддержка/хил/бафы | `managers/PhantomPartySupport.java`, рейд: `managers/PhantomPartyRaidCoordinator.java` (hate-менеджмент `addDamageHate`) |
| Вступление/рекрутинг | `managers/PhantomPartyMembership.java`, `PhantomPartyManager.recruitFromShout/joinFromTownFake/joinLivingBotParty` |
| Чат-команды (ASSIST, FOCUS_BOSS) | `managers/PhantomPartyCommands.java` + `PhantomPartyCommandRules.java` |
| Ключевые константы боевой координации | `ASSIST_MAX_RANGE=2200`, `ASSIST_SWITCH_MIN/MAX=400/1200`, `PEEL_MOVE_GRACE=1500`, `KITE_STEP_MAX=250`, `KITE_MAX_FROM_PARTY=1100` (`PhantomPartyManager`); кайт магов PvE: `KITE_TRIGGER_RANGE=160`, `KITE_STEP=300` и др. (`PhantomManager`); кайт лучников PvP: `KITE_TRIGGER_RANGE=300`, `KITE_RETREAT_DISTANCE=500`, `KITE_COOLDOWN_MS=3500` (`managers/PhantomPvpManager.java`) |
| Cold-партии | `java/org/l2jmobius/gameserver/livingpop/BotParties.java`, `LivingPopulationPlayerParties.java` |
| Fermata partypresence | `java/org/l2jmobius/gameserver/fermata/partypresence/` (`PartyPresence.java`, `PartyRoster.java`, `PartyRetention.java`) — клиентский протокол ростера партии, НЕ бот-AI |

Ассист-протокол TDD §12.2 частично уже есть: члены ассистят цели лидера по умолчанию, есть де-конфликт целей (`assignTargets`) и «focus boss»-команды. Нет: формального ассист-протокола по call-таргету, анти-зерг overkill-лимита, retreat/регрупп по HP% партии.

## 6. Кланы, войны, залы, осады

Ядро: `java/org/l2jmobius/gameserver/model/clan/Clan.java` (+`ClanMember`, `ClanPrivileges`); fork-добавления для ботов: `addBotMember`, `removeBotMember`, `setBotLevel`. Клановая таблица: `java/org/l2jmobius/gameserver/data/sql/ClanTable.java` (`createClan`, `destroyClan`, `storeClanWars(int,int)`, `deleteClanWars`, `getClanAllies`). Войны Interlude — однонаправленные строки `clan_wars` (`Clan.getWarList()/getAttackerList()`); класса `ClanWar` (поздние хроники) нет. Казна — реальный `model/itemcontainer/ClanWarehouse.java`.

Бот-кланы (`java/org/l2jmobius/gameserver/livingpop/`):

| Класс | Роль |
|---|---|
| `LivingClans.java` | реестр живых кланов, клановый лог |
| `LivingClanMembership.java` | основание/распад клана ботов (cold + hot пути) |
| `ClanRules.java` | чистые правила: кто основывает, Stance-темперамент, персистентная `ClanRules.Book` (в т.ч. обиды) |
| `ClanGrudges.java` | обиды клана: −100..+100, дневное затухание по темпераменту |
| `ClanWars.java` (~800 строк) | полный жизненный цикл войны: `declare()` → `ClanTable.storeClanWars`, мир, альянсы, cold-стычки и hot-бои (`PhantomManager.requestLivingWarFight`) |
| `ClanWarFights.java` | правила hot-боёв войны (`mayStart`: взаимная война, разрыв ≤10 уровней) |
| `ClanWarBattles.java`, `ClanLife.java`, `ClanHooks.java`, `ClanQuests.java` | бои/жизнь/хуки/квесты клана |
| `ClanGoals.java` + `ClanGoalDirector.java` | цели лидера (LEVEL/GEAR/CRAFT/RAID), бюджет казны |
| `ClanStores.java`, `LivingClanWarehouse.java` | закупки казной у реальных магазинов игроков |
| `ClanHallPass.java`, `ClanHalls.java` | ставки на аукционах залов (`ClanHallAuction.setBid`), рента |
| `LivingHallSieges.java`, `LivingSieges.java` | осады залов/замков бот-кланами (бумажные бои, персистентность) |
| `ClanCastleDirector.java`, `ClanCastleRules.java` | поведение клана с замком (налог, манор) |
| `ColdEconomy.java` | холодная экономика бота (адена, шоты; НЕ казна) |

Ванильные резиденции: `model/residences/` (`ClanHall`, `AuctionableHall`, `ClanHallAuction`), `model/siege/` (`Siege`, `SiegableHall`), менеджеры `ClanHallAuctionManager`, `CHSiegeManager`, `ClanHallTable`.

## 7. Существующий PvP/grudge-слой — вердикты по механикам TDD

| Механика TDD | Вердикт | Что есть |
|---|---|---|
| Обиды §6.2 (grudge, decay, персистентность) | **частично** | клановые обиды `ClanGrudges` (−100..+100, затухание, персистентность в `ClanRules.Book`); личная месть `livingpop/ColdRevenge.java`/`Revenge.java` (память киллов, труп-кемпинг). НЕТ: личных обид по схеме Прил. B (`bot_grudge`), half-life 3 дня, весов severity |
| Войны §8.3 (FSM TENSION→DECLARED→…) | **частично** | `ClanWars`: объявление из обид (`mayWar`: уровень клана ≥3, члены ≥ `ALT_CLAN_MEMBERS_FOR_WAR`), мир, альянсы. НЕТ: FSM-стадий TDD (VENDETTA/ATTRITION), кулдаунов 12 ч, warReserve |
| Спот-конфликты §9.1 | **частично** | `livingpop/SpotDisputes.java` + `SpotDisputeRules.java`: две единицы разных кланов в полной зоне → yield или бой (`PvpReferee.fight`), проигравшие избегают зону. НЕТ: тиров с 20 уровня, якорей §9.8, плотностного контеста |
| Полевой PvP/PK §8.6 | **есть (хорошо)** | `livingpop/ColdKarma.java` — полная cold-модель кармы (gain по `Formulas.calculateKarmaGain`, work-off по exp, дроп, Sin Eater Q422); применение — `livingpop/LivingPk.java`, `ColdKillOverride.java`; флаг/поезда — `livingpop/FlagTrainRules.java` (не флаговать у гвардов, реакции FIGHT/FLEE/ESCAPE). Hot-боты получают флаг/карму от сервера; конфиги `PhantomPvpEnabled`, `PhantomPvpBetweenPhantoms`, `PhantomPvpSelfDefense`, `PhantomPvpReactToFlagged`, `PhantomPvpPartyDefense`, `PhantomPvpClanDefense`, `PhantomPvpDuels`, `PhantomPvpOpenWorldGank`, `PhantomPvpDeathDrops`, `PhantomPvpMaxLevelGapAbovePlayer=6`, `PhantomPvpAggressorPercent=15` — `dist/game/config/Custom/FakePlayers.ini` |
| Спонтанные засады §9.7 | **частично** | PK-нападения по агрессии: `ColdKarma.prune` (aggression≥70, sociability≤30), `mayStrike` (жертва слабее на 1–9, белая, одна). НЕТ: кулдауна засад на партию, bandProximity (±1 тир) |
| PK-охота §9.6 | **нет** | не найдено (близкое: `FakePlayerGrudgeRules.forgetsWhitePlayer` — забывание агро на белых) |
| Каскад PvP-реакций | **есть (не utility)** | `managers/PhantomPvpDriver.pvpCombat()`: self-defense → clan/ally defense → revenge → PK strike → cursed weapon → war orders → react-to-flagged → spot defense → duels. Это приоритетный каскад, НЕ utility-скоринг §4.3 |
| L0-бой §4.2 | **частично** | `PhantomCombatActions.java`/`PhantomCombatController.java` (касты, LoS через `GeoEngine.canSeeTarget`), `PhantomSkillFeasibility`, `PhantomChargePlanner`, `PhantomCombatPolicy` (роли/контексты), зелья `PhantomCombatPotions`, кайты (см. §5). НЕТ: формальной FSM состояний TDD, retreat-порогов по партии |
| L1 utility-скоринг §4.3 | **нет** | (см. выше — каскад вместо скоринга) |
| L2-цели §4.4 | **частично** | `livingpop/GoalPlanner.java`, `NeedsEvaluator.java` (потребности/выбор зоны), `ClanGoals` (цели клана). Не GOAP, но каркас есть |
| L3 LLM-совет клана §7 | **нет** | LLM используется только для чата/сделок (§9 карты). Совета клана, JSON-меню действий, guardrails нет |
| L4 режиссёр §10 | **частично** | `livingpop/PopulationDirector.java` (уровневые банды, догон), `ZoneYield.java`, `MonsterLedger.java`, `MarketPrices.java`. НЕТ: анти-снежка, качелей, защиты новичков, minPvpLevel |
| PresenceRegistry §9.8 | **нет** | занятость зон cold-side в `ZoneCatalog` есть; реестра присутствия партий с TTL/задержкой нет |
| WorldEventBus/«Хроника» §14.4 | **нет** | есть `EventDispatcher` (in-process) и `SimExport` JSONL; ринг-буфера/ленты/SSE нет |
| Экономика войны §11 | **частично** | `ColdEconomy`, `BuyOrders`/`TownStock`/`MarketPrices`, `LivingTradeDesk`, казна `ClanWarehouse`, бюджет `ClanGoals.budget`. НЕТ: warReserve, компенсаций, военного дренажа |
| LLM Gateway §7.6 | **частично** | мост есть (`FakePlayerChatManager.callBridge` → brain_service :5000, `managers/BrainExecutor.java`), кэша/бюджетов/лога токенов/роутинга — нет (Python-сторона — Wi 0.3) |
| N5 персистентность | **есть** | `living_population_bots` (+`ColdBotDao`), клановые `ClanRules.Book`, `LivingHallSieges`, sim-часы `LivingPopulationStateFiles.java` |
| Stuck-detection Прил. F | **есть (свой)** | hot-боты: `HotColdHandoff` `STUCK_MS=30000` + `HandoffPolicy.stuckAction` (HOP→ESCAPE), `LivingMovement` hop 300; партия: `PhantomPartyMovement` stuck→телепорт-поп в слот. НЕТ: stuck_events-метрик по зонам, GK-return |

## 8. Конфиг-система

Паттерн custom-конфигов: класс публичных static-полей + `static load(String baseConfigPath)` через `org.l2jmobius.commons.util.ConfigReader`; вызов — из `java/org/l2jmobius/gameserver/config/ConfigLoader.java:116` (`ConfigLoader.init(baseConfigPath)` ← `GameServer.java:215`). Образец: `java/org/l2jmobius/gameserver/config/custom/FakePlayersConfig.java` ↔ `dist/game/config/Custom/FakePlayers.ini`.

**Рецепт BotAiConfig (Wi 0.6):** класс `BotAiConfig` в `config/custom` (пакет надстройки — по решению Wi 0.6), `load` читает `./<base>/Custom/BotAi` (ini), регистрация одной строкой в `ConfigLoader.init`. Альтернатива модульная (module-ини) не подходит: TDD требует серверный конфиг §3.4. Модульная система (module.json/GameModule/ModuleContext) остаётся для датапак-данных.

## 9. Чат-шлюз и LLM-мост (Java-сторона)

- Отправка чата ботом: `managers/FakePlayerChatManager.java` — `sendSayChat` (GENERAL, радиус 1250), `sendShoutChat` (SHOUT, глобально), `sendTradeChat` (TRADE, всем), whisper; пакет `network/serverpackets/CreatureSay.java`.
- LLM-мост: `FakePlayerChatManager.callBridge(...)` — POST на `http://127.0.0.1:5000/chat` (brain_service), метаданные в заголовках `X-FPC/X-Mode/X-Player/X-Speaker/X-Location/X-Deal*/X-Bot-*/X-Living-Memory/…`, ответ — текст; вызовы только через `managers/BrainExecutor.java` (ограниченный пул, никогда игровой ThreadPool). Аналогичные клиенты: `PhantomBuddyManager`, `PhantomPartyManager`, `PhantomPartyCommands`.
- Парсинг ответов/триггеров: `managers/FakePlayerChatParsing.java` (MEET/SHOP/TRADE/LFP/PARTY_ASK…), тесты `tests/java/FakePlayerChatParsingTest.java`.
- Решения о репликах cold: `livingpop/LivingShouts.java` (чистая библиотека: milestone/LFP/recruit), голос — `LivingVoice.java`/`LivingChatter.java`.
- Python-сторона brain_service (routes/providers/personas/memory, memory.json) — аудит Wi 0.3.
- Наблюдаемость: экспорт файлами — `livingpop/SimExport.java` (`LivingPopulation-samples.csv`, `-decisions.jsonl`, `-fights.jsonl`, `-economy.jsonl`), `LivingPopulationStateFiles.java` (clock, market, requests/give-results для l2admin). HTTP-сервера в java/ нет; веб-админка читает файлы. GM-панель в игре: `livingpop/LivingPopulationPanel.java` (`.livingpop`).

## 10. Dev-стенд (Wi 0.1)

- Сборка: `scripts/dev-build.sh` (ant `jar`, JDK 25 → `build/dist/libs`, деплой в `dist/libs`).
- БД: `scripts/dev-db-install.sh` — dev-схема `l2jmobiusinterlude_dev` (109 таблиц) из `dist/db_installer/sql/{login,game}` (+`raidboss_spawnlist_fix_2026-10.sql` в корне `dist/db_installer/sql/`); прод-схема не трогается. Конфиги БД (game+login `Database.ini`) указывают на dev-схему.
- Запуск: `scripts/dev-run.sh` (login+game, логи `logs/dev-stand/`), `--probe` — приёмочный бут-тест (готовность = «Server loaded in N seconds», ~12 с).
- Приёмка стенда: `scripts/verify-stand.sh` (5/5 зелёные, Wi 0.1 закрыт).

---

## 11. brain_service — Python-сторона LLM (Wi 0.3)

Пакет `brain_service/` — плоский (9 модулей, без подпакетов): `config.py`, `providers.py`, `routes.py`, `personas.py`, `memory.py`, `knowledge.py`, `contracts.py`, `diagnostics.py`, `__init__.py`; вход — `fpc_brain.py` (Flask, `127.0.0.1:5000`). Рефакторинг старого монолита: `fpc_brain.py` грузит knowledge + memory, поднимает Flask.

**API:** единственный эндпоинт `POST /chat` (`brain_service/routes.py`): тело = текст сообщения, весь контекст — в X-заголовках (полный список: `X-FPC`, `X-Mode`, `X-Location`, `X-Human`, `X-Player`, `X-Activity`, `X-Deal`, `X-Role`, `X-Partied`, `X-Buddy-Level/Class/State`, `X-Bot-Level/Class/Race/Gear`, `X-Speaker`, `X-Living-Memory` (URL-encoded JSON: mood/style/facts/clan/stance/war…), `X-Meet-State/Spot`, `X-Deal-Side/Item/Count/Unit-Price/Total-Price/Needs-Count/Decision/Last-Counter/Limit-Price/Enchant`). Ответ — plain text; пустая строка = «молчать» (и при любой ошибке). Режимы `X-Mode`: ITEM, LFP, OFFER, NOSELL, PARTY, PARTYEVENT, BUDDY, BUDDYCHAT, WHISPER (+living-вариант), FRIEND, SAY, SHOUT/SHOUTAMBIENT, LIVINGTRADE, TRADE/AMBIENT.

**Провайдеры** (`brain_service/config.py`): ровно 7, все через OpenAI-протокол (`openai` клиент): ollama (localhost:11434, дефолт gemma3:12b), koboldcpp (localhost:5001), deepseek (дефолт `PROVIDER`), openai (gpt-4o-mini), groq, openrouter, mistral. Ключи — env (`DEEPSEEK_API_KEY` и т.п., `.env` через python-dotenv). Роутинга НЕТ: активен один провайдер; fallback-цепочки нет; при недоступности — пустой ответ. Таймаут 40 с × (retries 0 + 1) + 3 с < 45 с Java-моста (инвариант `JAVA_BRIDGE_TIMEOUT_SECONDS`); ollama keep-warm каждые 120 с.

**Персоны:** `GLOBAL_RULES` («конституция»: анти-инъекции, PG-13, факты мира) + детерминированный голос `_voice(md5(имя бота))`: тон (18) × интерес (8) × регистр (4) × филлеры (7) × опечатки (3), температура 0.8–1.25. Одно имя = одна личность через рестарты. Файлов персон нет.

**Память:** файл `memory/fpc_memory.json` (НЕ «memory.json» из §1.1 TDD — имя связано в этой карте), атомарная запись; схема: `{<player lower>: {player, trade[], party[], social[]}}`, ≤18 фактов/категорию, обрезка 220 симв., дедуп. Память глобальна по игроку (боты делят). Эфемерно: conversations deque(20) с TTL 6 ч + локи на диалог; say/shout логи deque(12).

**Знания:** `knowledge/*.txt` (курируемые 00–50 + генерируемые 60–90 через `tools/build_knowledge.py`), подбор тегами/уровнем.

**Вердикты по §7.6 TDD (экономия токенов):**

| Требование §7.6 | Статус |
|---|---|
| Кэш ответов | **нет** — каждый /chat = новый вызов LLM |
| Суточные бюджеты токенов | **нет** — только тайм-бюджет (40 с/вызов) |
| Лог токенов на вызов | **частично** — `diagnostics.py` пишет в консоль латентность/длины (символы, не токены; `BRAIN_LOG_CONTENT`); персистентного `llm_call_log` нет |
| Роутинг local/API | **нет** — один провайдер |
| Rate limiting | **нет** |
| Лимиты промпта | частично — `max_tokens` зашиты по режимам (20–80) |
| Fallback без LLM | **нет заготовленных реплик** — только тишина (комментарий в коде о «canned chat» устарел) |

Для LLM Gateway TDD (Фаза 3): заготовленный fallback-слой, кэш, бюджет и `llm_call_log` — всё новое; точка входа Java уже есть (`callBridge`/`BrainExecutor`, см. §9 карты).

## 12. Веб-админка и наблюдаемость (Wi 0.3)

- **l2admin** — `tools/l2admin/` : самодостаточный HTML (`index.html`, исходники `src/`), без бэкенда; данные — файлами через File System Access API (браузер) или WebView2 + `native-bridge.js` (пакетный режим). Панели: ini-редакторы (Rates/Phantoms/Phantom PvP/Olympiad/RB), Phantom Playstyles (ротации скиллов), Bot Clans, карта популяции (geodata-рельеф, круги, маршруты), Living Population (Overview/World map/Bots с paperdoll и Give item/Rankings/Clans/Custom/Market/History — реплей analysis-экспорта).
- **Server center** — `dist/launcher-app/` (C# WPF) + Java-мост `java/org/l2jmobius/commons/ui/ServerCenterBridge.java` (`-Dlivingworld.serverCenter=true`): пишет `log/server-center.json` (pid, heap, players, livingBots) каждые 2 с + журналы `server-center.{0,1}.jsonl` (2×4 МиБ). Портов нет — только файлы.
- **GM-панель модуля** — `.livingpop` (4 вкладки Sim/Bots/Stuck/Pilot), команды watch/goto/hot/cold/speed; канал данных тот же analysis-экспорт (§9 карты).
- Для «Хроники мира» TDD (§14.4): готового SSE/HTTP-канала нет; наблюдаемый паттерн — файлы рядом со снапшотом (`dist/game/log/`) + файловая интеграция l2admin. Решение о канале (файлы/SSE) — спека Фазы 5.

## 13. Существующие тесты (Wi 0.3)

- **`tests/run_all.sh`** — главный регресс: (а) компиляция ~200 прод-классов + ~110 Java main-классов из `tests/java/` (стандартная конвенция: без JUnit, тест = класс с `main()`, pass = exit 0; новые классы добавляются в `PROD_SOURCES`/`JAVA_MAIN_CLASSES`); (б) Node-тесты l2admin (`tests/js/`, пропуск без node); (в) `python3 tools/gen_ini_defaults.py --check`; (г) Python unittest с моком LLM (`PROVIDER=ollama`, call_llm мокается). Не нужны: сервер, БД, ant. Время: минуты.
- **`tests/run_protocol.sh`** — клиентский протокол (P110*, ~70 тестов): компилирует всё `java/` javac'ом. ⚠️ хардкод `JAVA_HOME=/usr/lib/jvm/java-25-openjdk-amd64` (Linux-раннер) — на macOS требует правки окружения; официальный прогон — `tests/run_protocol.ps1`.
- Семейства: `run_living_population.py` (characterization движка по built-core), `run_living_population_database.py` (docker-контейнер БД), `run_scenarios.sh` (real server + MariaDB), `run_measure.sh` (hot-vs-cold замер), `run_phantom_*.py`, `run_module_*.py`, `run_party_defense.py`, `run_skill_checks.py`, `run_cast_outcome.py`, `run_living_economy.py`, `quest_reach.py`; `brain_eval.py` — единственный, кому нужен живой LLM.
- **Пробный прогон на стенде (Wi 0.3, 2026-12-15):** `JAVA_HOME=<openjdk@25> PATH=<jdk>/bin:<server>/.venv/bin:$PATH bash tests/run_all.sh` → Java-харнессы все PASS; Node 8/8 PASS; Python brain 300 тестов / 3 ошибки (все `tests/test_publish_release.py` — релизный тулинг `dist/launcher/publish-release.sh`, требует окружение публикации; pre-existing, не чиним — §0.1 п.3); `gen_ini_defaults.py --check` — drift `tools/l2admin/src/config.js` против .ini существует на main (pre-existing). Вывод: регресс-база работоспособна; эталонная команда запуска — с JAVA_HOME + `.venv` (мозгу нужны flask/openai/python-dotenv: `python3 -m venv .venv && .venv/bin/pip install -r requirements.txt`).
- Для botai-тестов: конвенция main()-харнессов `tests/java/` + приёмочные скрипты `scripts/verify-*.sh` (уже используются в Фазе 0); интеграционные — по образцу `run_scenarios.sh`.

## 14. Персистентность: таблицы и DAO (Wi 0.3)

- **Пул БД:** `java/org/l2jmobius/commons/database/DatabaseFactory.java` (HikariCP `HikariDataSource`); DAO-паттерн: `try (Connection con = DatabaseFactory.getConnection())` — образец `java/org/l2jmobius/gameserver/livingpop/ColdBotDao.java`.
- **Таблицы модулей Living Worlds:** только 2 — `living_population_bots`, `living_town_listings` (`dist/game/modules/living-population/sql/install.sql`; удаление — remove.sql; менеджер модулей ставит их сам).
- **Файловое состояние** (рядом со снапшотом, каталог `dist/game/log/`): `LivingPopulation-clans.txt` (ClanRules.Book — кланы+обиды, атомарная запись), `-sieges.txt`, `-clanquests.txt`, `-clock.txt` (sim-время), `-strife.txt`, `-market.json`, `-buyorders.txt`, анализ: `-samples.csv`/`-decisions.jsonl`/`-fights.jsonl`/`-economy.jsonl`, l2admin: `-requests.json`/`-give-results.json`.
- **Ядерные таблицы** (db_installer, 99 файлов SQL): `characters`, `items`, `clan_data`, `clan_wars`, `clanhall*`, `olympiads` и т.д. — полный список `dist/db_installer/sql/game/`.
- Новые таблицы TDD (Прил. B: `bot_profile`, `bot_grudge`, …): по паттерну ColdBotDao + HikariCP; размещение DDL — решение спеки Фазы 2 (module sql vs db_installer).

## Связывание: компоненты TDD §3.1/§3.2 → реальный код и точки расширения §3.4

| Компонент TDD | Реальная опора в сборке | Новый код botai |
|---|---|---|
| FakePlayer Core | cold: `ColdBot` + `ColdBotDao`; hot: `PhantomManager.spawnLivingPopulationPhantom` → `PhantomCharacterFactory` | не заменяется; botai читает `LivingPopulationManager.getInstance()`/`PhantomManager.livingPopulationPhantoms()` |
| BehaviorKernel (L0–L2) | тики: `PhantomManager.startSupervising` (ThreadPool), `LivingPopulationLifecycle.schedule` (отдельный executor) | свой шардированный executor по образцу Lifecycle; перебор hot-ботов через `livingPopulationPhantoms()` |
| CombatCoordinator | `PhantomPartyManager` (ассист, роли), `assignTargets`, `PhantomCombatActions/Controller` | надстройка: ассист-протокол §12.2, анти-зерг §12.4 |
| PresenceRegistry | `World.forEachVisibleObject*` (hot), `ZoneCatalog` (cold) | новый сервис; таргет — только через World/seenCreatures |
| WorldEventBus | `EventDispatcher` + `EventType` (94 типа) | подписки ON_CREATURE_DEATH/ON_PLAYER_PVP_KILL/ON_CLAN_WAR_* → кольцевой буфер + дрейнер |
| StrategicMind (L3) | `ClanRules.Book`, `ClanGrudges`, `LivingClans`, `ClanGoals` | новый: совет клана, guardrails; решения применяются через `ClanWars.declare()` и др. |
| WorldDirector (L4) | `PopulationDirector`, `ZoneYield`, `MonsterLedger` | новый: метрики/анти-снежок/защита новичков |
| SocialGraph | `Relationships`/`RelationRules` (relation tick 10 c), `ClanGrudges`, `ColdRevenge` | новые таблицы Прил. B (`bot_profile`, `bot_grudge`, …) + DAO по образцу `ColdBotDao` |
| EconomyModule | `ColdEconomy`, `ClanWarehouse`, `ClanGoals.budget`, `BuyOrders`/`TownStock` | надстройка: warReserve, компенсации |
| LLM Gateway | `FakePlayerChatManager.callBridge` (:5000), `BrainExecutor` | новый gateway: кэш, бюджеты, `llm_call_log`; продолжает ходить в brain_service |
| Persistence | `ColdBotDao`, `TownStockDao`, module `sql/install.sql` | DAO в `com/livingworlds/botai/persistence` по тем же паттернам |
| Observability | `SimExport`, `LivingPopulationStateFiles` | KPI-счётчики + экспорт файлами (тот же канал к админке) |

Точки подключения §3.4 (сводка): спавн — `spawnLivingPopulationPhantom`; AI-таск — свой scheduler (образец `LivingPopulationLifecycle.schedule`); смерть/убийство — `ON_CREATURE_DEATH`/`ON_PLAYER_PVP_KILL`; события клана — `ON_PLAYER_CLAN_*`/`ON_CLAN_WAR_*`; чат — `FakePlayerChatManager`/brain_service; конфиги — `ConfigLoader.init` + `config/custom/BotAiConfig` (ini: `dist/game/config/Custom/`).

## 15. Якоря зон §9.1/§9.8 (Wi 0.4)

**Артефакты:** `data/botai/zone-anchors.json` (79 якорей), `data/botai/zone-corridors.json` (75 коридоров), генератор `scripts/extract-anchors.py`, валидатор `scripts/verify-anchors.sh`.

**Метод:** координаты — из спавн-данных сборки: зоны+споты `dist/game/modules/living-population/data/zones.xml` (597 охотничьих зон); Cemetery — сырые спавны `dist/game/data/spawns/Aden/Cemetery.xml` (генератор зон не выделил «Cemetery» в отдельную зону; уровни мобов — `dist/game/data/stats/npcs/`). Кластеризация: жадная по xy (≤3000), Cruma/ToI — раздельно по z-этажам; якорь = центроид кластера. Тир — по фактическим уровням зон (средняя полоса), не по строке TDD; отклонения — в поле `note` каждого якоря и в таблице ниже. Радиус 1500 (Прил. E), вместимость: 2 (вес <0.7) / 3 (≥0.7).

**Коридоры:** MST по тирам (связность гарантируется), `travel: geo` (≤25k) / `gk` (дальние — через города), waypoints — прямые кандидаты, все `vetted:false` → гео-веттинг Wi 0.5 (Прил. F).

**Существенные отклонения фактических данных от таблицы §9.1** (данные побеждают, §0.1 п.7):

| Спот §9.1 | Тир TDD | Тир по данным | Уровни по данным |
|---|---|---|---|
| Cruma Tower | 20–40 | 20–40 **и** 40–60 | 29–50 (этажи разноуровневые) |
| Ant Nest | 40–60 | 20–40 | 28–35 |
| Tower of Insolence | 40–60 (50–60) | 60–76 | 60–75 (этажей ниже 60 в данных нет) |
| Cemetery (Aden) | 60–76 (70+) | 40–60 | 50–60 |
| Ketra / Varka | 60–76 | 76+ | 72–80 / 76–80 |
| Valley of Saints | 76+ | 60–76 | 60–65 |
| Blazing Swamp / Hot Springs / Swamp of Screams | 76+ | 60–76 | 70–75 / 73–76 / 66–69 |
| Death Pass | 28–34 | 20–40 | 35–37 |
| Partisan Hideaway | 25–33 | 20–40 | 30–35 (зоны сборки: «Floran Agricultural Area») |
| Ruins of Agony | 18–25 | 20–40 | 17–22 |

Следствие для дизайна: фактический «верхний пояс 76+» = Imperial Tomb, Forge of the Gods, Monastery of Silence, Ketra, Varka; Valley of Saints фактически пояс 60–76. Нижний пояс 20–40 реален и плотен (30 якорей). Вопрос владельцу — принять данные тиры или скорректировать спот-лист (см. журнал).

## 16. Гео-веттинг якорей (Wi 0.5, Прил. F.2)

**Артефакты:** `data/botai/geo-vetting.json` (79 якорей), прогоны `scripts/geo-probe.sh` (66 hot-ботов, HandoffAllHot, фазовые банды по тирам, 45 мин после маркера готовности), парсер `scripts/parse-stuck.py`, приёмка `scripts/verify-geo.sh`; логи прогона — `logs/geo-probe/`.

**Результат пробы 2026-12-15:** 66 ботов засеяны (уровни 1–75), 39 ботов распределены по 20 якорям всех четырёх тиров (20-40/40-60/60-76/76+); **0 событий застревания** (строки `Stuck?` watchdog'а `HotColdHandoff`, порог HotStuckSeconds=180 с) за 45 мин горячего времени → все 20 якорей `ok`, **чёрный список пуст**. Интерпретация: watchdog сборки сам разрешает короткие стопы (лестница HOP→ESCAPE с 30 с), длительных (>3 мин) не было; якоря §9.1 проходимы. 59 якорей — `nodata` (планировщик завёл ботов и в зоны вне списка §9.1: Catacomb of the Witch, Outlaw Forest, Garden of Wild Beasts…), их веттинг — по мере освоения в Фазе 2+ или отдельной пробой с принудительным распределением.

**Ограничение честности:** одна проба, одна плотность; `stuck_rate=0` при 39 бот-якорях статистически слаб для зон с 1–2 ботами. Для Фазы 4 (коридоры, rally-точки) — повторные пробы по Прил. F.2/F.3.

## Открытые вопросы к владельцу (переносятся в журнал)

1. **Hot/cold и масс-бои:** TDD предполагает ботов-`Player` in-process (N1); сборка материализует только ближних к игрокам (`HandoffActivationRadius=3000`, `HandoffAllHot=False`). Для масс-боёв §9 нужен выбор: (а) поднимать `HandoffAllHot`/`HandoffMaxHotBots` на время событий (дорого: CPU/RAM), (б) расширенная cold-модель масс-боя с материализацией только точки столкновения, (в) гибрид. Рекомендую (в); вопрос Фазы 1.
2. Дубли PvP-логики: каскад `PhantomPvpDriver` и TDD L1-скоринг конфликтуют по духу; предложение — BehaviorKernel L1 для hot-ботов живой популяции включается флагом и не трогает городских/олимпийских фантомов. Уточнить при специровании Фазы 1.
