#!/usr/bin/env bash
#
# Runs the whole stabilization regression suite - both standalone Java harnesses and the Python brain
# tests - and prints one combined pass/fail summary. Exit code is 0 only if every suite passes.
#
# Usage (from anywhere):
#   ./tests/run_all.sh
#
# Requirements: a JDK (javac/java on PATH; JDK 21+ is fine - the harnesses use no JDK-25 features) and
# Python 3 with the brain's deps installed (flask, openai, python-dotenv). Neither the game classpath
# nor Ant is needed: the tested classes depend only on the JDK/Python standard libraries.

set -u

# Resolve the project root (this script lives in <root>/tests) and work from there so all the relative
# paths below are stable no matter where the script is invoked from.
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
ROOT_DIR="$(dirname "${SCRIPT_DIR}")"
cd "${ROOT_DIR}" || exit 2

# The suite must find a real JDK on its own: /usr/bin/javac is the macOS stub
# ("Please visit java.com"). Same convention as dev-build.sh.
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
if [ -x "$JAVA_HOME/bin/javac" ]; then
	export PATH="$JAVA_HOME/bin:$PATH"
fi

# Pick a Python interpreter (prefer the brain venv: it has openai/flask/dotenv installed).
# Script-relative, never CWD-relative: a fresh clone or a merge worktree running
# this suite from anywhere resolves the same venv instead of falling through to
# a bare python3 and failing with ModuleNotFoundError (the main-merge push, 2026-12-22).
if [ -x "${ROOT_DIR}/.venv/bin/python" ]; then
	PY="${ROOT_DIR}/.venv/bin/python"
elif command -v python3 >/dev/null 2>&1; then
	PY="python3"
elif command -v python >/dev/null 2>&1; then
	PY="python"
else
	PY=""
fi

# The pure production classes under test, and the test classes that exercise them. To add a new Java
# harness later: drop its production class in PROD_SOURCES, its test in tests/java/, and the test's
# main class name in JAVA_MAIN_CLASSES.
PROD_SOURCES=(
)
# botai game-free sources are glob-expanded (the hand list drifted across Wi).
# Plain while-read, not mapfile: the dev Mac runs bash 3.2, where mapfile does not
# exist - it killed this whole suite from 17 Dec until 22 Dec. Excluded is the
# runtime scaffold: BotAiBootstrap + the kernel classes extracted from it in R1
# (LivingBotAdapter, GeoHealerPass reach engine/Bootstrap statics; MassState and
# HotFacts are their uncovered state carriers) plus ClanCrests/MercCommand
# (engine imports). director/Hunt.java is IN the set since R2: RbHuntLedger and
# its harness construct it nonstop.
BOTAI_GAMEFREE=()
while IFS= read -r f; do
	BOTAI_GAMEFREE+=("$f")
done < <(find java/com/livingworlds/botai -name "*.java" ! -path "*/kernel/BotAiBootstrap.java" ! -path "*/kernel/LivingBotAdapter.java" ! -path "*/kernel/GeoHealerPass.java" ! -path "*/director/MassState.java" ! -path "*/kernel/HotFacts.java" ! -path "*/social/MercCommand.java" ! -path "*/social/ClanCrests.java" | sort)
PROD_SOURCES+=("${BOTAI_GAMEFREE[@]}")
PROD_SOURCES+=(
	"java/org/l2jmobius/commons/util/ConfigUpdates.java"
	"java/org/l2jmobius/commons/util/Rnd.java"
	"java/org/l2jmobius/commons/time/TimeUtil.java"
	"java/org/l2jmobius/commons/util/ConfigReader.java"
	"java/org/l2jmobius/gameserver/config/custom/FakePlayersConfig.java"
	"java/org/l2jmobius/gameserver/config/EnchantRates.java"
	"java/org/l2jmobius/gameserver/model/skill/AbnormalType.java"
	"java/org/l2jmobius/gameserver/managers/PhantomPvpManager.java"
	"java/org/l2jmobius/gameserver/managers/LootHandoverRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomOlympiadRules.java"
	"java/org/l2jmobius/gameserver/model/olympiad/OlympiadRewardRules.java"
	"java/org/l2jmobius/gameserver/model/olympiad/OlympiadCalendar.java"
	"java/org/l2jmobius/gameserver/model/sevensigns/SevenSignsCalendar.java"
	"java/org/l2jmobius/gameserver/managers/PhantomEncounterRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomFightRules.java"
	"java/org/l2jmobius/gameserver/managers/FakePlayerChatParsing.java"
	"java/org/l2jmobius/gameserver/managers/FakePlayerStorePricing.java"
	"java/org/l2jmobius/gameserver/managers/FakePlayerStoreMath.java"
	"java/org/l2jmobius/gameserver/managers/FakePlayerStoreEligibility.java"
	"java/org/l2jmobius/gameserver/managers/FakePlayerNameFactory.java"
	"java/org/l2jmobius/gameserver/managers/PhantomBuffReservations.java"
	"java/org/l2jmobius/gameserver/managers/TownFakeInviteRules.java"
	"java/org/l2jmobius/gameserver/managers/FakePlayerGrudgeRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomSkillFallbackRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomCombatController.java"
	"java/org/l2jmobius/gameserver/managers/PhantomCombatPolicy.java"
	"java/org/l2jmobius/gameserver/managers/PhantomChargePlanner.java"
	"java/org/l2jmobius/gameserver/managers/PhantomPartyDowntime.java"
	"java/org/l2jmobius/gameserver/managers/PhantomPartyCommandRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomMoveAside.java"
	"java/org/l2jmobius/gameserver/model/spawns/SpawnSpread.java"
	"java/org/l2jmobius/gameserver/managers/PhantomRaidRing.java"
	"java/org/l2jmobius/gameserver/managers/PhantomAlliedRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomCombatPotions.java"
	"java/org/l2jmobius/gameserver/taskmanagers/AutoPotionNotice.java"
	"java/org/l2jmobius/gameserver/managers/PhantomCasterPositioning.java"
	"java/org/l2jmobius/gameserver/managers/PhantomServitorRules.java"
	"java/org/l2jmobius/gameserver/managers/PhantomSupportBands.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanWarBattles.java"
	"java/org/l2jmobius/gameserver/livingpop/WarBattleRules.java"
	"java/org/l2jmobius/gameserver/livingpop/StatusRace.java"
	"java/org/l2jmobius/gameserver/livingpop/StatusArchetype.java"
	"java/org/l2jmobius/gameserver/livingpop/StatusDream.java"
	"java/org/l2jmobius/gameserver/livingpop/BotTraits.java"
	"java/org/l2jmobius/gameserver/modules/SupportBand.java"
	"java/org/l2jmobius/gameserver/handler/StockBoard.java"
	"java/org/l2jmobius/gameserver/handler/CommunityBoardOverrides.java"
	"java/org/l2jmobius/gameserver/managers/PhantomEncounterBuffs.java"
	"java/org/l2jmobius/gameserver/managers/PhantomSpotRules.java"
	"java/org/l2jmobius/gameserver/managers/PlayerGearRules.java"
	"java/org/l2jmobius/gameserver/model/stats/HitChance.java"
	"java/org/l2jmobius/gameserver/modules/Json.java"
	"java/org/l2jmobius/gameserver/modules/OutcomeResist.java"
	"java/org/l2jmobius/gameserver/modules/LootShareRules.java"
	"java/org/l2jmobius/gameserver/modules/ModuleException.java"
	"java/org/l2jmobius/gameserver/modules/ModuleResourceType.java"
	"java/org/l2jmobius/gameserver/modules/MapEdits.java"
	"java/org/l2jmobius/gameserver/modules/ModuleResourceRegistry.java"
	"java/org/l2jmobius/gameserver/modules/ModuleIdRange.java"
	"java/org/l2jmobius/gameserver/modules/ModuleValidator.java"
	"java/org/l2jmobius/gameserver/modules/ModuleDatabaseSpec.java"
	"java/org/l2jmobius/gameserver/modules/ModuleManifest.java"
	"java/org/l2jmobius/gameserver/modules/ModuleManifestReader.java"
	"java/org/l2jmobius/gameserver/modules/ModuleHandles.java"
	"java/org/l2jmobius/gameserver/modules/ModuleClans.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingPopulationConfig.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdBot.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdKillOverride.java"
	"java/org/l2jmobius/gameserver/livingpop/CarriedState.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdCursed.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdKarma.java"
	"java/org/l2jmobius/gameserver/livingpop/BotParties.java"
	"java/org/l2jmobius/gameserver/livingpop/BotDuels.java"
	"java/org/l2jmobius/gameserver/livingpop/BotLottery.java"
	"java/org/l2jmobius/gameserver/livingpop/BotRace.java"
	"java/org/l2jmobius/gameserver/livingpop/BotTraits.java"
	"java/org/l2jmobius/gameserver/livingpop/PartyHistory.java"
	"java/org/l2jmobius/gameserver/livingpop/ShoutLog.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingTrade.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingShouts.java"
	"java/org/l2jmobius/gameserver/livingpop/Relationships.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingVoice.java"
	"java/org/l2jmobius/gameserver/livingpop/RelationRules.java"
	"java/org/l2jmobius/gameserver/livingpop/RecommendRules.java"
	"java/org/l2jmobius/gameserver/livingpop/PartyRoomRules.java"
	"java/org/l2jmobius/gameserver/livingpop/FlagTrainRules.java"
	"java/org/l2jmobius/gameserver/livingpop/EventDraftPick.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingChatter.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingLines.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanLife.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanCastleRules.java"
	"java/org/l2jmobius/gameserver/livingpop/Crafters.java"
	"java/org/l2jmobius/gameserver/livingpop/Crystallizer.java"
	"java/org/l2jmobius/gameserver/livingpop/GoalRoute.java"
	"java/org/l2jmobius/gameserver/livingpop/WantedList.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdQuest.java"
	"java/org/l2jmobius/gameserver/livingpop/RecipeGoals.java"
	"java/org/l2jmobius/gameserver/livingpop/Subclasses.java"
	"java/org/l2jmobius/gameserver/livingpop/SoulCrystals.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdOlympiad.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdHeroes.java"
	"java/org/l2jmobius/gameserver/livingpop/HotOlympiad.java"
	"java/org/l2jmobius/gameserver/livingpop/Augments.java"
	"java/org/l2jmobius/gameserver/livingpop/Enchanting.java"
	"java/org/l2jmobius/gameserver/livingpop/GearRules.java"
	"java/org/l2jmobius/gameserver/livingpop/WeaponRules.java"
	"java/org/l2jmobius/gameserver/livingpop/ArmorRules.java"
	"java/org/l2jmobius/gameserver/livingpop/BuffTemplates.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdProgression.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdSeedPlan.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingLists.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdBotStatus.java"
	"java/org/l2jmobius/gameserver/livingpop/PopulationDirector.java"
	"java/org/l2jmobius/gameserver/livingpop/HandoffPolicy.java"
	"java/org/l2jmobius/gameserver/managers/CrestRules.java"
	"java/org/l2jmobius/gameserver/livingpop/NeedsEvaluator.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdEconomy.java"
	"java/org/l2jmobius/gameserver/livingpop/DecisionLog.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingSpotlight.java"
	"java/org/l2jmobius/gameserver/livingpop/ZoneCatalog.java"
	"java/org/l2jmobius/gameserver/livingpop/ForgeAreas.java"
	"java/org/l2jmobius/gameserver/livingpop/BeastFeeding.java"
	"java/org/l2jmobius/gameserver/livingpop/ManorPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/PotionPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/ChestRules.java"
	"java/org/l2jmobius/gameserver/livingpop/BotStores.java"
	"java/org/l2jmobius/gameserver/livingpop/GearPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/GearSources.java"
	"java/org/l2jmobius/gameserver/livingpop/SupplyPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/GoalPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/SevenSignsRules.java"
	"java/org/l2jmobius/gameserver/livingpop/FestivalRules.java"
	"java/org/l2jmobius/gameserver/livingpop/FestivalDirector.java"
	"java/org/l2jmobius/gameserver/livingpop/MammonRules.java"
	"java/org/l2jmobius/gameserver/livingpop/StrifeContest.java"
	"java/org/l2jmobius/gameserver/livingpop/ZoneChooser.java"
	"java/org/l2jmobius/gameserver/livingpop/BotMounts.java"
	"java/org/l2jmobius/gameserver/livingpop/TravelLeg.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingRoute.java"
	"java/org/l2jmobius/gameserver/livingpop/TownWalks.java"
	"java/org/l2jmobius/gameserver/livingpop/QuestBook.java"
	"java/org/l2jmobius/gameserver/livingpop/TownErrands.java"
	"java/org/l2jmobius/gameserver/livingpop/TravelConfig.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdLife.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdLifeTravel.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdLifeShopping.java"
	"java/org/l2jmobius/gameserver/livingpop/AdenaBoost.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdLifeCrafting.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdLifeQuests.java"
	"java/org/l2jmobius/gameserver/livingpop/QuestScriptSpawns.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdLifeWorldActivities.java"
	"java/org/l2jmobius/gameserver/livingpop/EconomyLedger.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingClock.java"
	"java/org/l2jmobius/gameserver/livingpop/MammonRotation.java"
	"java/org/l2jmobius/gameserver/livingpop/SiegeCalendar.java"
	"java/org/l2jmobius/gameserver/livingpop/HallClock.java"
	"java/org/l2jmobius/gameserver/livingpop/ResolverShutdown.java"
	"java/org/l2jmobius/gameserver/livingpop/SimExport.java"
	"java/org/l2jmobius/gameserver/livingpop/WriteBehind.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingSupplies.java"
	"java/org/l2jmobius/gameserver/livingpop/CrowdRules.java"
	"java/org/l2jmobius/gameserver/livingpop/ZoneYield.java"
	"java/org/l2jmobius/gameserver/livingpop/TownCrowd.java"
	"java/org/l2jmobius/gameserver/livingpop/DropYield.java"
	"java/org/l2jmobius/gameserver/livingpop/TownStock.java"
	"java/org/l2jmobius/gameserver/livingpop/BuyOrders.java"
	"java/org/l2jmobius/gameserver/livingpop/MarketPrices.java"
	"java/org/l2jmobius/gameserver/livingpop/BotStalls.java"
	"java/org/l2jmobius/gameserver/livingpop/BotHennas.java"
	"java/org/l2jmobius/gameserver/livingpop/BotItems.java"
	"java/org/l2jmobius/gameserver/livingpop/BotSpares.java"
	"java/org/l2jmobius/gameserver/livingpop/ShotDemand.java"
	"java/org/l2jmobius/gameserver/livingpop/ShotCrafting.java"
	"java/org/l2jmobius/gameserver/livingpop/MerchantPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/RaidLoot.java"
	"java/org/l2jmobius/gameserver/livingpop/RaidPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/GrandBossEntry.java"
	"java/org/l2jmobius/gameserver/livingpop/Sepulchers.java"
	"java/org/l2jmobius/gameserver/livingpop/DimensionalRifts.java"
	"java/org/l2jmobius/gameserver/livingpop/RaidStats.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanRules.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanGrudges.java"
	"java/org/l2jmobius/gameserver/livingpop/PhaseSnapshot.java"
	"java/org/l2jmobius/gameserver/livingpop/CustomBots.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanWarFights.java"
	"java/org/l2jmobius/gameserver/livingpop/SpotDisputeRules.java"
	"java/org/l2jmobius/gameserver/livingpop/SpotDisputes.java"
	"java/org/l2jmobius/gameserver/livingpop/Revenge.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdRevenge.java"
	"java/org/l2jmobius/gameserver/livingpop/PvpReferee.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanGoals.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanHalls.java"
	"java/org/l2jmobius/gameserver/livingpop/HallSieges.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanHooks.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdFishing.java"
	"java/org/l2jmobius/gameserver/livingpop/FishRewards.java"
	"java/org/l2jmobius/gameserver/livingpop/ClanQuests.java"
	"java/org/l2jmobius/gameserver/livingpop/GearCrafting.java"
	"java/org/l2jmobius/gameserver/livingpop/GearOrders.java"
	"java/org/l2jmobius/gameserver/livingpop/PlayerRequests.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdRisk.java"
	"java/org/l2jmobius/gameserver/livingpop/MonsterLedger.java"
	"java/org/l2jmobius/gameserver/livingpop/SimGameClock.java"
	"java/org/l2jmobius/gameserver/livingpop/ColdBosses.java"
	"java/org/l2jmobius/gameserver/livingpop/ClassPath.java"
	"java/org/l2jmobius/gameserver/livingpop/SkillPlanner.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingGear.java"
	"java/org/l2jmobius/gameserver/livingpop/GiveItems.java"
	"java/org/l2jmobius/gameserver/livingpop/EnchantValue.java"
	"java/org/l2jmobius/gameserver/livingpop/ZoneCombat.java"
	"java/org/l2jmobius/gameserver/livingpop/LivingChat.java"
)
JAVA_MAIN_CLASSES=(
	# Registered 2026-12-22: written 17-18 Dec but never wired into this list while
	# the suite was down (mapfile/bash-3.2), so they never ran once. CouncilDecisionDaoTest
	# SKIPs without a local dev mysql (same pattern as PersistenceDaoTest).
	"ClanBriefTest"
	"ContestPunishTest"
	"CouncilDecisionDaoTest"
	"VictimCampTest"
	"AnchorClusterTest"
	# R2 2026-12-22: the hunt lifecycle ledger extracted from rbHuntTick.
	"RbHuntLedgerTest"
	# R3 2026-12-22: the march/travel state machines extracted from driveGoal.
	"HuntMarchTest"
	"AnchorTravelTest"
	"SpotContestTest"
	"FactionTest"
	"RbPlanTest"
	"MassBattleTest"
	"PkHuntTest"
	"MercServiceTest"
	"ActivityWindowsTest"
	"GeoHealerTest"
	"BotAiConfigTest"
	"BehaviorKernelTest"
	"TickMonitorTest"
	"CombatFsmTest"
	# M49 2026-12-23: hp-aware fight fatigue (press the wounded, BOT-2026-056).
	"FightFatigueTest"
	"PotionThresholdsTest"
	"L1ScoringTest"
	"FocusBusTest"
	"DisciplineTest"
	"RetreatSignalTest"
	"OverkillTest"
	"SafePointTest"
	"PursuitTest"
	"EventBusTest"
	"PersistenceDaoTest"
	"TraitTuningTest"
	"HostilityClassifierTest"
	"GrudgeFlowTest"
	"LlmGatewayTest"
	"CouncilTest"
	"CouncilFlowTest"
	"KarmaPolicyTest"
	"GrudgePkWeightTest"
	"AmbushRollTest"
	"GoapLiteTest"
	"SpotPickerTest"
	"PresenceRegistryTest"
	"WorldMetricsTest"
	"WorldDirectorTest"
	"EconomyFlowTest"
	"GeoLearnedTest"
	"GeoRouterTest"
	"HotTriggersTest"
	"ConfigUpdatesTest"
	"LootHandoverRulesTest"
	"FakePlayerChatParsingTest"
	"TradeAdParserTest"
	"FakePlayerStorePricingTest"
	"FakePlayerStoreMathTest"
	"FakePlayerStoreEligibilityTest"
	"FakePlayerNameFactoryTest"
	"PhantomBuffReservationsTest"
	"PhantomPvpManagerTest"
	"PhantomOlympiadRulesTest"
	"OlympiadRewardRulesTest"
	"SimCalendarTest"
	"PhantomEncounterRulesTest"
	"PhantomFightRulesTest"
	"TownFakeInviteRulesTest"
	"FakePlayerGrudgeRulesTest"
	"PhantomSkillFallbackRulesTest"
	"PhantomCombatControllerTest"
	"PhantomClassPolicyTest"
	"PhantomPartyDowntimeTest"
	"PhantomPartyCommandRulesTest"
	"PhantomMoveAsideTest"
	"SpawnSpreadTest"
	"PhantomRaidRingTest"
	"PhantomAlliedRulesTest"
	"PhantomCombatPotionsTest"
	"AutoPotionNoticeTest"
	"PhantomCasterPositioningTest"
	"PhantomServitorRulesTest"
	"PhantomSupportBandsTest"
	"ClanWarBattlesTest"
	"WarBattleRulesTest"
	"PhantomEncounterBuffsTest"
	"PhantomSpotRulesTest"
	"ModuleFrameworkTest"
	"MapEditsTest"
	"OutcomeResistTest"
	"ModuleLootShareTest"
	"LivingPopulationTest"
	"LivingTravelTest"
	"LivingShoppingTest"
	"BotPurseTest"
	"LivingCraftingTest"
	"LivingQuestProgressionTest"
	"QuestScriptSpawnsTest"
	"LivingPartyRulesTest"
	"LivingClanActivityTest"
	"LivingWorldActivityTest"
	"BotAuditRulesTest"
	"EconomyLedgerTest"
	"MarketPricesTest"
	"BotStallsTest"
	"LivingClockTest"
	"ColdKillOverrideTest"
	"HitChanceTest"
	"CommunityBoardOverridesTest"
	"MonsterLedgerTest"
	"SiegeCalendarTest"
	"ResolverShutdownTest"
	"SimExportTest"
	"WriteBehindTest"
	"BotItemsTest"
	"QuestBookTest"
	"WeaponRulesTest"
	"ArmorRulesTest"
	"BuffTemplatesTest"
	"LivingShoutsTest"
	"RelationshipsTest"
	"LivingVoiceTest"
	"RelationRulesTest"
	"RecommendRulesTest"
	"PartyRoomRulesTest"
	"FlagTrainRulesTest"
	"EventDraftPickTest"
	"LivingChatterTest"
	"LivingTradeTest"
	"LivingLinesTest"
	"ClanGrudgesTest"
	"PhaseSnapshotTest"
	"CustomBotsTest"
	"ModuleClanTitheTest"
	"LivingListsTest"
	"EnchantRatesTest"
	# M52 2026-12-23: scroll-buy wants the target level, not just the safe one (BOT-2026-062).
	"EnchantScrollBuyTest"
	# M53 2026-12-24: Creature.getAI lazy-init must not take the instance monitor
	# (BOT-2026-070, the 2026-12-23 22:46 MinionList AB-BA that froze the cold sim).
	"AiInitLockOrderTest"
	# M54 2026-12-24: the status race the bots see - the Java port of status_index
	# (BOT-2026-071, rank/score/delta on every living bot each minute).
	"StatusRaceTest"
	# M56 2026-12-24: the personal path to status - archetype lanes from traits,
	# tycoons gamble twice over (BOT-2026-072).
	"StatusArchetypeTest"
	# M58 2026-12-24: the dream each lane chases - the nearest milestone, told
	# when it is passed (BOT-2026-074).
	"StatusDreamTest"
	# M59 2026-12-24: the learned-geo store is written by the resolver and
	# serialized by the periodic - one lock, no torn saves (BOT-2026-076).
	"GeoLearnedSyncTest"
	"AbnormalMezGroupTest"
	"PlayerGearRulesTest"
	"GiveItemsTest"
	"EnchantValueTest"
	# SP-4/T-35 2026-12-24: the spectator Spotlight channel - a shout request
	# reaches a hot bot or expires audibly, never vanishes silently.
	"LivingSpotlightTest"
)

failures=0
summary=()

record()
{
	# record <label> <ok:0|1>
	if [ "$2" -eq 0 ]; then
		summary+=("PASS  $1")
	else
		summary+=("FAIL  $1")
		failures=$((failures + 1))
	fi
}

echo "==============================================================="
echo " Living World regression suite"
echo " root: ${ROOT_DIR}"
echo "==============================================================="

# ---- Java harnesses -------------------------------------------------------
echo
echo ">>> Java: compiling standalone harnesses"
if ! command -v javac >/dev/null 2>&1; then
	echo "    javac not found on PATH - skipping Java harnesses."
	for main in "${JAVA_MAIN_CLASSES[@]}"; do
		record "java ${main} (skipped: no javac)" 1
	done
else
	# Coverage (stage 1 of the 2026-12-22 quality plan): attach the JaCoCo agent
	# when scripts/quality-setup.sh has run once. Without the agent: SKIP, not FAIL.
	JACOCO_AGENT=""
	if [ -f build/quality/jacoco/jacocoagent.jar ]; then
		JACOCO_AGENT="build/quality/jacoco/jacocoagent.jar"
		rm -f build/jacoco.exec
	fi
	rm -rf build/test-classes
	# The lock-order harness exercises the vendor Creature tree; -sourcepath compiles
	# exactly what Creature references (third-party deps from dist/libs), before the
	# curated sources. Creature.java itself is an explicit unit: always from source.
	if ! javac -d build/test-classes -sourcepath java -cp "dist/libs/*" "java/org/l2jmobius/gameserver/model/actor/Creature.java" "tests/java/AiInitLockOrderTest.java"; then
		echo "    Creature tree compile failed."
	fi
	if javac -d build/test-classes -cp "build/test-classes:dist/libs/*" "${PROD_SOURCES[@]}" tests/java/*.java; then
		for main in "${JAVA_MAIN_CLASSES[@]}"; do
			echo
			echo ">>> Java: ${main}"
			# The lock-order harness rides the vendor Creature tree: the jar fills
			# what the precompile did not emit (supertypes, engine deps).
			MAIN_CP="build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar"
			if [ "${main}" = "AiInitLockOrderTest" ]; then
				MAIN_CP="build/test-classes:dist/libs/*"
			fi
			if java ${JACOCO_AGENT:+-javaagent:$JACOCO_AGENT=destfile=build/jacoco.exec,append=true} -cp "${MAIN_CP}" "${main}"; then
				record "java ${main}" 0
			else
				record "java ${main}" 1
			fi
		done
		# botai line/branch coverage gate against quality/coverage-floor.json (repo root).
		if [ -n "$JACOCO_AGENT" ] && [ -f build/quality/jacoco/jacococli.jar ] && [ -f "${ROOT_DIR}/../quality/coverage-floor.json" ]; then
			echo
			echo ">>> Java: botai coverage report"
			if java -jar build/quality/jacoco/jacococli.jar report build/jacoco.exec --classfiles build/test-classes --sourcefiles java/com/livingworlds/botai --name botai --xml build/jacoco.xml >/dev/null 2>&1 && python3 "${ROOT_DIR}/../quality/coverage_gate.py" build/jacoco.xml "${ROOT_DIR}/../quality/coverage-floor.json"; then
				record "java botai coverage" 0
			else
				record "java botai coverage" 1
			fi
		elif [ -n "$JACOCO_AGENT" ]; then
			summary+=("SKIP  java botai coverage (no quality/coverage-floor.json)")
		else
			summary+=("SKIP  java botai coverage (run scripts/quality-setup.sh once)")
		fi
	else
		echo "    Java compilation FAILED."
		for main in "${JAVA_MAIN_CLASSES[@]}"; do
			record "java ${main} (compile failed)" 1
		done
	fi
fi

# ---- JavaScript: the l2admin playstyle editor -----------------------------
# The panel is a single dependency-free HTML file, so the harness reads index.html and evaluates its
# script in a stub - it always tests the shipping code. Node is optional here: skip if it's missing.
echo
echo ">>> JavaScript: playstyle editor (tools/l2admin)"
if ! command -v node >/dev/null 2>&1; then
	echo "    node not found on PATH - skipping (optional suite)."
	summary+=("SKIP  js playstyle editor (no node)")
else
	if node tests/js/playstyle_editor_test.js; then
		record "js playstyle editor" 0
	else
		record "js playstyle editor" 1
	fi
	echo
	echo ">>> JavaScript: bot clans editor (tools/l2admin)"
	if node tests/js/botclans_editor_test.js; then
		record "js bot clans editor" 0
	else
		record "js bot clans editor" 1
	fi
	echo
	echo ">>> JavaScript: adena rate rows (tools/l2admin)"
	if node tests/js/rates_list_entry_test.js; then
		record "js adena rate rows" 0
	else
		record "js adena rate rows" 1
	fi
	echo
	echo ">>> JavaScript: living bot gear line (tools/l2admin)"
	if node tests/js/living_gear_label_test.js; then
		record "js living gear line" 0
	else
		record "js living gear line" 1
	fi
	echo
	echo ">>> JavaScript: living give item picker (tools/l2admin)"
	if node tests/js/living_give_item_test.js; then
		record "js living give item" 0
	else
		record "js living give item" 1
	fi
	echo
	echo ">>> JavaScript: Living Population history view (tools/l2admin)"
	if node tests/js/living_history_test.js; then
		record "js living history" 0
	else
		record "js living history" 1
	fi
	echo
	echo ">>> JavaScript: native file bridge (tools/l2admin desktop app)"
	if node tests/js/native_bridge_test.js; then
		record "js native bridge" 0
	else
		record "js native bridge" 1
	fi
	echo
	echo ">>> JavaScript: bot navigation layers (tools/l2admin Population map)"
	if node tests/js/navlayers_test.js; then
		record "js bot navigation layers" 0
	else
		record "js bot navigation layers" 1
	fi
fi

# ---- l2admin shipped defaults ---------------------------------------------
echo
echo ">>> l2admin: shipped .ini defaults are up to date"
if python3 tools/gen_ini_defaults.py --check; then
	record "l2admin ini defaults" 0
else
	record "l2admin ini defaults" 1
fi

# ---- dashboard exporter: rolling-24h kill ledger (BOT-2026-051) ----------
echo
echo ">>> dashboard: kill-24h ledger selftest"
if "${PY:-python3}" "${ROOT_DIR}/../scripts/gen-dashboard.py" --selftest >/dev/null; then
	record "dashboard kill24 selftest" 0
else
	record "dashboard kill24 selftest" 1
fi

# ---- status-race index math (BOT-2026-069) -------------------------------
echo
echo ">>> status index: percentile/gini/ladder/mobility selftest"
if "${PY:-python3}" "${ROOT_DIR}/../scripts/status_index.py" --selftest >/dev/null; then
	record "status index selftest" 0
else
	record "status index selftest" 1
fi

# ---- Arena spectator API suite (service/spectator) -----------------------
echo
echo ">>> spectator: readers/domain/contract/API on fixture corpus"
if "${PY:-python3}" -m pytest "${ROOT_DIR}/../service/spectator/tests" -q --tb=short >/dev/null 2>&1; then
	record "spectator api suite" 0
else
	record "spectator api suite" 1
fi

# ---- Arena web: build determinism + UI helpers ---------------------------
echo
echo ">>> spectator web: build --check + node ui test"
if "${PY:-python3}" "${ROOT_DIR}/../service/spectator/web/build.py" --check >/dev/null 2>&1 && node "${ROOT_DIR}/../service/spectator/web/test/util_test.js" >/dev/null 2>&1; then
	record "spectator web build+ui" 0
else
	record "spectator web build+ui" 1
fi

# ---- Python brain tests ---------------------------------------------------
echo
echo ">>> Python: brain regression tests"
if [ -z "${PY}" ]; then
	echo "    No python interpreter found - skipping."
	record "python brain tests (skipped: no python)" 1
else
	# PROVIDER=ollama lets fpc_brain.py import without a DeepSeek key or a live LLM endpoint.
	py_out="$(PROVIDER=ollama "${PY}" -m unittest discover -s tests -p "test_*.py" -v 2>&1)"
	py_rc=$?
	echo "${py_out}"
	# Mirror CI's guard: a zero-test run reports "OK" but must not count as a pass.
	if [ "${py_rc}" -eq 0 ] && printf '%s' "${py_out}" | grep -Eq "Ran 0 tests"; then
		echo "    No Python tests were collected - treating as failure."
		record "python brain tests (0 collected)" 1
	else
		record "python brain tests" "${py_rc}"
	fi
fi

# ---- Summary --------------------------------------------------------------
echo
echo "==============================================================="
echo " Summary"
echo "==============================================================="
for line in "${summary[@]}"; do
	echo "  ${line}"
done
echo "---------------------------------------------------------------"
if [ "${failures}" -eq 0 ]; then
	echo "  ALL SUITES PASSED"
	echo "==============================================================="
	exit 0
fi
echo "  ${failures} SUITE(S) FAILED"
echo "==============================================================="
exit 1
