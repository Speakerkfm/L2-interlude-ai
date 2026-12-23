/*
 * Living Worlds PvP AI overlay — configuration registry.
 *
 * Wi [PHASE-0.6] botai-skeleton. Every tunable of the TDD
 * (l2-livingworlds-pvp-ai-bots-tdd.md, Прил. E) lives here; defaults are the
 * TDD values. The owner tunes the server without code changes via
 * dist/game/config/Custom/BotAi.ini (loaded by ConfigLoader.init).
 *
 * No behavior is attached to any of these fields yet: consumers appear in
 * Phases 1-5. This class is data only.
 */
package com.livingworlds.botai.config;

import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.commons.util.ConfigReader;

public class BotAiConfig
{
	// Master switch (Phase 1, owner decision 2026-12-15: the overlay is flag-gated
	// for hot living-population bots only; not part of TDD Прил. E). Default: off.
	public static boolean BOT_AI_ENABLED = false;
	/** Dev-stand only: feed scripted CombatStimulus sequences to materialized bots so FSM transitions are observable without PvP sources (Wi 1.2 AC4). */
	public static boolean SELF_TEST = false;
	/** How many hot bots the selftest injector drives (verify-fsm needs >= 10 distinct bots). */
	public static int SELF_TEST_BOTS = 20;
	/** Dev-stand only: assist-protocol pipeline smoke (Wi 1.4) — synthetic perception, real FocusBus/Discipline/FSM/executor. */
	public static boolean ASSIST_SELF_TEST = false;
	/** §12.2 order-following probability until traits arrive (Phase 2). */
	public static double DISCIPLINE_DEFAULT = 0.9;
	/** FocusBus entry lifetime; the leader refreshes by republishing (Wi 1.4). */
	public static int FOCUS_TTL_MS = 5000;
	/** §12.3 safe point distance on the ray away from the hostile (Wi 1.5). */
	public static int RETREAT_SAFE_DIST = 1500;
	/** Arrival radius at the safe point that flips the stimulus's atSafePoint (Wi 1.5). */
	public static int SAFE_POINT_RADIUS = 300;
	/** Wi 1.7: jsonl event journal on/off (metrics of the phase rely on it). */
	public static boolean EVENT_LOG_ENABLED = true;
	/** Wi 2.9b: per-cast combat journal (log/BotAi-combat.jsonl). */
	public static boolean COMBAT_JOURNAL = false;
	/** Wi 2.9b stand keep-warm — re-hot cooled healthy rows so the roster holds. */
	public static boolean STAND_KEEP_WARM = false;

	/** 48h-soak composition guard: hot slots are for the mature world — a hot
	 * newborn (organic birth under this level) is a wasted slot; keep-warm
	 * cools it and refills with mature hunters. Symmetric with the heat-side
	 * SQL filter (level>=17). */
	public static int KEEP_WARM_MIN_LEVEL = 17;
	/** P1: unresolved-fight watchdog — disengage beyond this many ms. */
	public static long FIGHT_MAX_MS = 45_000L;
	/** P1: pair cooldown after a stalemate disengage. */
	public static long PAIR_COOLDOWN_MS = 180_000L;
	/** M49: press-the-wounded window — a fight with target hp below
	 * PRESS_TARGET_HP and own hp above PRESS_SELF_HP runs on to this cap
	 * instead of fatiguing at FIGHT_MAX_MS (BOT-2026-056: 2006 stalemates,
	 * 0 PvP kills — the 45s cap cut every fight before the lethal window). */
	public static long FIGHT_PRESS_MAX_MS = 90_000L;
	public static double PRESS_TARGET_HP = 0.35;
	public static double PRESS_SELF_HP = 0.50;
	/** Wi 3.4 stand: deterministically clan-assign materialized bots (dev only). */
	public static boolean STAND_CLANS = false;
	/** Wi 3.1 master gate: council calls leave the process only when true. */
	public static boolean LLM_ENABLED = false;
	/** Wi 3.1 gateway transport (model itself lives in LLM_API_MODEL, Прил. E). */
	public static String LLM_BASE_URL = "https://open.bigmodel.cn/api/paas/v4";
	public static String LLM_API_KEY = ""; // env BOTAI_LLM_API_KEY wins; never a real key here
	public static int LLM_TIMEOUT_MS = 60_000; // measured: glm-4.5-flash ~14s trivial, reasoning overhead
	public static int LLM_EXECUTOR_THREADS = 2;
	/** Wi 2.7 rotate BotAi-events.jsonl to .1 beyond this size. */
	public static int EVENT_LOG_MAX_BYTES = 10 * 1024 * 1024;
	/** Baseline loot pickup radius before traits (Wi 2.2 fallback). */
	public static int LOOT_RADIUS = 800;
	/** §8.6: own karma above this → FARM_PASSIVE + town/guard avoidance. */
	public static int PK_KARMA_THRESHOLD = 5;
	/** §9.1/§9.7: parties below this level do not start spontaneous fights (§9.7 roll floor). */
	public static int PARTY_MIN_LEVEL = 20;
	/** Wi 2.6 (§4.4): goal re-evaluation cadence, s. */
	public static int GOAL_REEVAL_SEC = 30;
	/** Wi 2.6 (§4.4): gear score at/below which GEAR_UP wins. */
	public static double GEAR_UP_SCORE = 0.5;
	/** Wi 2.6 (§4.4): adena deficit % that also triggers GEAR_UP. */
	public static int GEAR_UP_ADENA_DEFICIT_PCT = 60;
	/** Wi 2.6 (§4.4): inventory fullness that triggers TRADE. */
	public static int TRADE_INVENTORY_PCT = 90;
	/** Wi 2.6 (§4.4): grudge sum needed for AVENGE (with clan revenge on). */
	public static int AVENGE_GRUDGE_MIN = 3;
	/** Wi 2.6 (§9.1): occupancy penalty per bot already on the anchor. */
	public static double SPOT_COMPETITION_WEIGHT = 0.05;
	/** M26a: distance cost of a farm anchor, per 10k units — makes cross-map
	 * repicks pay (80k hop costs 8 x weight) so occupancy rebalance pushes
	 * bots to the next-nearest zone, not across the world. */
	public static double SPOT_DISTANCE_WEIGHT = 1.0;
	/** M26b: farm travel below this range walks on the engine's A* even with
	 * no straight line; only longer relocations may GK. */
	public static int TRAVEL_WALK_MAX = 25000;

	/** M28: after a pursuit breaks off, no new hostile for this long — the
	 * goal layer gets its turn (Ithor livelock: chase chains starved farming). */
	public static long PURSUIT_COOLDOWN_MS = 12_000L;

	/** M30: hard total budget for one pursuit chain — visibility flicker must
	 * not refresh the per-sighting cap forever (Quoran/Ithrimzar). */
	public static long PURSUIT_CHAIN_MAX_MS = 45_000L;

	// E.1 Ticks and performance (§5)
	public static int SHARD_COUNT = 8;
	public static int L0_PERIOD_MS = 250;
	public static int L0_IDLE_PERIOD_MS = 500;
	public static int L0_BUDGET_MS = 5;
	public static int L0_IDLE_BUDGET_MS = 3;
	public static int L1_PERIOD_MS = 1000;
	public static int L1_IDLE_PERIOD_MS = 2000;
	public static int L2_PERIOD_MS = 30000;
	public static int L2_IDLE_PERIOD_MS = 60000;
	public static int ATTENTION_RADIUS = 2500;
	public static int MAX_CONSECUTIVE_FAILS = 10;

	// E.2 Combat and coordination (§4.2-4.3, §12)
	public static double W_THREAT = 1.0;
	public static double W_FOCUS = 2.0;
	public static double W_DIST = 0.8;
	public static double W_LOWHP = 0.6;
	public static double W_GRUDGE = 0.5;
	public static double W_CALL = 1.5;
	public static int KITE_MIN_RANGE = 300;
	public static int KITE_SAFE_RANGE = 600;
	public static int HEAL_START_PCT = 30;
	public static int HEAL_STOP_PCT = 70;
	public static int RETREAT_HP_PCT = 35;
	/** M40: 1.5 counted every legal target in the 2500-unit attention radius —
	 * in a zerg zone passers-by permanently pushed whole parties into the
	 * sticky RETREAT walk (89% of all retreat signals were "outnumbered").
	 * 2.0 against enemies that are actually within sight of the fight. */
	public static double RETREAT_ENEMY_ADVANTAGE = 2.0;
	/** M40: only enemies this close to the party count for the advantage
	 * check (the fight you are in, not the zerg you can see). */
	public static int RETREAT_ENEMY_SIGHT = 900;
	public static int REGROUP_MIN_ALIVE = 6;
	public static int OVERKILL_LIMIT = 3;
	public static int ENGAGE_JITTER_MIN_MS = 200;
	public static int ENGAGE_JITTER_MAX_MS = 800;
	public static int REACTION_DELAY_MIN_MS = 150;
	public static int REACTION_DELAY_MAX_MS = 400;
	public static int POTION_HP_PCT = 40;
	public static int POTION_MP_PCT = 25;

	// E.3 Grudges, wars, alliances (§6.2, §8.3-8.4)
	public static int GRUDGE_HALFLIFE_DAYS = 3;
	public static int TENSION_THRESHOLD = 25;
	public static int WAR_DECLARE_THRESHOLD = 40;
	public static double TENSION_GRUDGE_MULTIPLIER = 2.0;
	public static int MIN_WAR_MEMBERS = 15;
	public static int WAR_COOLDOWN_HOURS = 12;
	public static int ALLIANCE_MAX = 2;
	public static int ALLIANCE_BREAK_COOLDOWN_HOURS = 6;
	public static int VENDETTA_IDLE_HOURS = 48;
	public static int PEACE_GRACE_HOURS = 24;
	public static long ATTRITION_PEACE_THRESHOLD = 200000;

	// E.4 Clan council and LLM (§7)
	public static int COOLDOWN_WAR_REVIEW_MIN = 120;
	public static int COOLDOWN_POST_BATTLE_MIN = 30;
	public static int COOLDOWN_DIPLOMACY_MIN = 15;
	public static int COOLDOWN_ALLIANCE_MIN = 360;
	public static int COOLDOWN_BUDGET_MIN = 60;
	public static int COOLDOWN_RECRUIT_MIN = 10;
	public static int COUNCIL_MAX_PER_DAY = 8;
	public static double MIN_CONFIDENCE = 0.5;
	public static int MAX_GUARDRAIL_REJECTS_IN_ROW = 2;
	public static String LLM_LOCAL_MODEL = "gemma3:12b"; // brain_service default local model (config.py)
	public static String LLM_API_MODEL = "glm-4.5-flash"; // owner 2026-12-16: bigmodel v4; empty = local-only
	public static int LLM_CACHE_TTL_MIN = 30;
	public static long LLM_DAILY_TOKEN_BUDGET = 500000;
	public static int LLM_BRIEF_MAX_TOKENS = 700;
	public static int LLM_PERSONA_MAX_TOKENS = 120;
	public static int LLM_REPLY_MAX_TOKENS = 200;
	public static int CHAT_REPLIES_PER_HOUR = 4;
	public static boolean CHAT_LOCAL_ONLY = true;

	// E.5 Spots and economy (§9.1, §11)
	public static int CONTEST_DENSITY_THRESHOLD = 8;
	public static int CONTEST_RANGE = 1500;
	public static double CHEST_SHARE_MIN = 0.10;
	public static double CHEST_SHARE_MAX = 0.30;
	public static long WAR_RESERVE = 100000;
	public static long COMPENSATION_COST = 50000;
	public static boolean ECONOMY_ENABLED = true;
	public static boolean HOT_TRIGGERS_ENABLED = false;
	public static int HOT_TRIGGER_BUDGET = 10;
	public static double KPI_TOPUP_FLOOR = 0.5;
	public static double MERC_REWARD_SHARE_MAX = 0.30;
	public static int PRIME_TIME_START = 18;
	public static int PRIME_TIME_END = 23;
	public static double NIGHT_SLEEP_SHARE = 0.5;
	private static final Map<String, Double> SPOT_WEIGHTS = new HashMap<>();
	public static final double SPOT_WEIGHT_DEFAULT = 0.5;

	// E.6 Director and newbie protection (§10)
	public static int DIRECTOR_CYCLE_MINUTES = 30;
	public static double GINI_ALERT = 0.45;
	public static double GINI_TARGET = 0.35;
	public static int POWER_TOP_PERCENTILE = 80;
	public static int EVENTS_MAX_CONCURRENT = 1;
	public static int MIN_PVP_LEVEL = 20;
	public static double PLAYER_KILL_SHARE_ALERT = 0.40;
	public static boolean PLAYER_AGGRO_AUTO_REGULATE = false;
	public static double AMBUSH_AGGRESSION_THRESHOLD = 0.70;
	public static int AMBUSH_COOLDOWN_MIN = 120;
	public static int SPOT_CLAIM_MINUTES = 5;
	public static int SPOT_CONTEST_DENSITY = 2;
	public static int SPOT_ULTIMATUM_SEC = 10;
	public static int SPOT_ULTIMATUM_COOLDOWN_SEC = 600;
	public static double SPOT_CONTEST_UTILITY_BASE = 0.5;
	public static double CONTEST_PUNISH_RATIO_MAX = 0.5;
	public static double CONTEST_PUNISH_PROB = 0.2;
	public static int CONTEST_PUNISH_HUNT_MIN = 10;

	/** M34: a punitive hunt that killed nobody inside this window aborts and
	 * cools the target down (parked PKs otherwise farm pursuers forever). */
	public static int CONTEST_PURGE_ABORT_SEC = 300;
	/** M34: after an aborted purge the same target is not re-hunted for this long. */
	public static int CONTEST_PURGE_COOLDOWN_SEC = 600;

	/** M36: a boss with this many foreign parties within 4k of its live
	 * position is skipped for hunt assignment this window (Carnamakos camps
	 * inside the cruma contest zerg and grinds hunt parties down). */
	public static int RB_ZERG_PARTIES = 5;
	/** M38: an anchor with this many kills in the last 10 minutes is a
	 * grinder — cold hot-wakes skip bots parked there (cruma zerg ate 37
	 * of 50 window kills while KPI_TOPUP kept delivering fresh bots). */
	public static int HOT_WAKE_GRINDER_KILLS = 6;
	/** M37: a hunt that never engaged expires after this many minutes
	 * (the march window — GK legs plus a 53k-unit epic walk fit inside). */
	public static int RB_HUNT_ENGAGE_DEADLINE_MIN = 30;
	/** M37: a hunt that engaged but produced no kill expires at this total
	 * age from assignment — without expiry, zombie hunts squat every
	 * concurrent slot and assignment dies until restart. */
	public static int RB_HUNT_TOTAL_CAP_MIN = 60;

	/** M35 (owner request): karma after a PK turns the killer into a murderer
	 * whose only goal is clearing the location of players until its death
	 * (death zeroes karma and ends the rampage). */
	public static boolean MURDERER_ENABLED = true;
	/** M41: a rampage with zero claims after this many minutes lapses into
	 * hermitry — the killer farms far away while red (KarmaPolicy keeps him
	 * out of towns) instead of ghost-chasing runners forever. A claim re-arms
	 * the rampage; death still clears karma (Quorodoth: karma frozen 40+ min,
	 * 42 re-ascends, 0 victims). */
	public static int MURDERER_LAPSE_MIN = 10;
	/** M41: tireless does not mean endless — one chase may last this long,
	 * then the rampage switches victims (murderers were 47% of slice pursuit
	 * lines, mostly 'lost, chasing' ghost loops). */
	public static int MURDERER_PURSUIT_MAX_SEC = 90;
	public static int CONTEST_WITHDRAW_BENCH_MIN = 10;
	public static int CONTEST_WITHDRAW_BENCH_STRIKES = 3;
	public static int CONTEST_WITHDRAW_MIGRATE = 3;
	public static boolean RB_HUNT_ENABLED = true;
	public static int RB_HUNT_MIN_MEMBERS = 3;
	public static int RB_HUNT_RADIUS = 30000;
	public static int RB_HUNT_MAX_PARTIES = 2;
	public static int RB_HUNT_COOLDOWN_MIN = 90;
	public static int RB_HUNT_SCAN_SEC = 60;
	public static int RB_HUNT_MAX_CONCURRENT = 8;
	public static boolean EPIC_HUNT_ENABLED = true;

	/** M21: grand bosses behind scripted/instance entrances — unreachable on
	 * foot no matter the pathfinder; never assigned as epic hunt targets.
	 * Antharas 29019, Baium 29020, Valakas 29026, Frintezza 29045. */
	public static final java.util.Set<Integer> EPIC_UNREACHABLE = java.util.Set.of(29019, 29020, 29026, 29045);
	public static int EPIC_MAX_PARTIES = 2;
	public static int EPIC_HUNT_RADIUS = 60000;
	public static boolean EPIC_STAND_SPAWN = false;
	public static boolean MASS_BATTLE_ENABLED = true;
	public static int MASS_BATTLE_COOLDOWN_MIN = 240;
	public static int MASS_BATTLE_MIN_PARTIES = 2;
	public static int WAVE_DELAY_SEC = 20;
	public static int MASS_BATTLE_WINDOW_MIN = 10;
	public static boolean MASS_STAND_PRIME = false;
	public static boolean FACTION_AXIS_ENABLED = true;
	public static int FACTION_GRUDGE_BOOST = 2;
	public static long MERC_REWARD_MIN = 100000;
	public static int MERC_CONTRACT_TTL_MIN = 60;
	public static int MERC_MAX_JOINS_PER_DAY = 3;
	public static boolean MERC_STAND_PRIME = false;
	// Wi 4.8 (§9.5): окна активности — масс-события только в прайм
	public static boolean ACTIVITY_WINDOWS_ENABLED = false;
	// Wi 4.10 GeoHealer (async geo monitor/healer)
	public static boolean GEO_HEALER_ENABLED = true;
	public static int GEO_HEALER_PERIOD_SEC = 30;
	public static int GEO_STUCK_WINDOW_SEC = 45;
	public static int GEO_STUCK_MIN_DELTA = 150;
	public static int GEO_SPOT_BLACKLIST_MIN = 30;

	/** 48h-soak: demote only the truly stuck (was a hardcoded 5 — the healer
	 * cooled 25 bots/min against keep-warm's 25 heats/min and the churn parked
	 * ~800 phantom Players in engine memory) and bench a demoted bot from
	 * keep-warm so the pair cannot loop. */
	public static int GEO_DEMOTE_STRIKES = 8;
	/** Wi 5.6 s1: stuck-cell verdicts older than this stop blocking nudge targets. */
	public static int GEO_STUCK_TTL_MIN = 1440;
	/** Rotating-killer anti-camp: deaths at one anchor (any killers) before forced migration. */
	public static int PVP_VICTIM_MIGRATE_DEATHS = 3;
	/** Rotating-killer anti-camp: the death-count window, minutes. */
	public static int PVP_VICTIM_CAMP_WINDOW_MIN = 30;
	/** M43: anchors within this radius of each other are one cluster — deaths
	 * accumulate per cluster (the cruma belt: 15 deaths spread over 2-3 towers
	 * never tripped the per-anchor threshold), and migration/eviction exclude
	 * the whole cluster instead of re-picking the next tower over. */
	public static int PVP_VICTIM_CLUSTER_RADIUS = 4000;
	/** Solo zerg-evasion: distinct parties in radius that make a lone bot hold fire. */
	public static int PVP_SOLO_PRESSURE_PARTIES = 2;
	public static int GEO_DEMOTE_BENCH_MIN = 30;
	public static int ANCHOR_BENCH_RETRY_MIN = 30;
	public static boolean GEO_HEALER_TELEPORT = false;
	/** Wi 4.10: GK-jump long travels the foot path cannot serve (dungeons, cross-map). */
	public static boolean TRAVEL_GK = true;
	public static int BAND_PROXIMITY_AMBUSH = 1;
	public static double PK_HUNT_PER_PARTY_PER_HOUR = 0.15;
	public static double PK_HUNT_AGGRESSION_MIN = 0.65;
	public static int PK_HUNT_COOLDOWN_MIN = 45;
	public static int PK_HUNT_MAX_PATROLS = 6;
	public static int PK_HUNT_WINDOW_MIN = 15;
	public static boolean PK_KARMA_AWARENESS = true;
	public static int SNOWBALL_TOP_HOURS = 48;

	// E.7 KPI targets (§14.1)
	public static int KPI_PVP_INCIDENTS_PER_HOUR = 10;
	public static int KPI_PVP_INCIDENTS_LOW_TIER_PER_HOUR = 4;
	public static int KPI_PK_SKIRMISHES_PER_DAY = 6;
	public static int KPI_MASS_BATTLES_PER_DAY = 12;
	public static int KPI_MEDIAN_MASS_BATTLE_SIZE = 20;
	public static int KPI_ACTIVE_WARS_MIN = 2;
	public static int KPI_ACTIVE_WARS_MAX = 4;
	public static int KPI_TOKENS_PER_DECISION = 2000;
	public static int KPI_P95_L0_MS = 8;
	public static double KPI_CPU_MAX = 0.60;
	public static double KPI_BOTS_STABILITY = 0.98;
	public static double KPI_PLAYER_KILL_SHARE_ALERT = 0.40;

	// E.8 Zone convergence (§9.8)
	public static int ZONE_RADIUS = 1500;
	public static int ZONE_CAPACITY = 2;
	public static int PRESENCE_TTL_SEC = 180;
	public static int INTEL_DELAY_SEC = 60;
	public static int PRESENCE_HEARTBEAT_SEC = 30;
	public static int MIN_PARTIES_PER_BAND = 6;
	public static int LONELY_PARTY_MINUTES = 20;
	public static int ASSEMBLY_GRACE_MIN = 5;
	public static int BATTLE_START_RADIUS = 1200;
	public static int PURSUIT_MAX_SEC = 10;
	public static int KPI_ENCOUNTER_RATE_PER_BAND = 3;
	public static int KPI_ZONE_PARTY_DENSITY = 2;
	public static int KPI_ASSEMBLY_TIME_MIN = 15;

	// E.9 World chronicle (§14.4)
	public static int EVENT_RING_BUFFER_SIZE = 1000;
	public static double EVENT_PUBLISH_BUDGET_MS = 0.1;
	public static int EVENT_FEED_LATENCY_MS = 1000;
	public static int MASS_BATTLE_SUMMARY_SEC = 30;
	public static int EVENT_BURST_PER_MIN = 30;
	public static int EVENTS_DROPPED_ALERT = 0;

	/** Weight of a spot anchor (slug from data/botai/zone-anchors.json), §9.1. */
	public static double spotWeight(String slug)
	{
		return SPOT_WEIGHTS.getOrDefault(slug, SPOT_WEIGHT_DEFAULT);
	}

	/**
	 * M49: hp-aware fight fatigue — the fight knobs read as one block so
	 * load() stays under the ratchet's NCSS eye (BOT-2026-056).
	 */
	private static void loadFightKnobs(ConfigReader r)
	{
		FIGHT_MAX_MS = (long) (r.getDouble("fightMaxSec", FIGHT_MAX_MS / 1000.0) * 1000.0);
		PAIR_COOLDOWN_MS = (long) (r.getDouble("pairCooldownMin", PAIR_COOLDOWN_MS / 60000.0) * 60000.0);
		FIGHT_PRESS_MAX_MS = (long) (r.getDouble("fightPressMaxSec", FIGHT_PRESS_MAX_MS / 1000.0) * 1000.0);
		PRESS_TARGET_HP = r.getDouble("pressTargetHpPct", PRESS_TARGET_HP * 100.0) / 100.0;
		PRESS_SELF_HP = r.getDouble("pressSelfHpPct", PRESS_SELF_HP * 100.0) / 100.0;
	}

	public static void load(String baseConfigPath)
	{
		final ConfigReader r = new ConfigReader("./" + baseConfigPath + "/Custom/BotAi.ini");

		BOT_AI_ENABLED = r.getBoolean("botAiEnabled", BOT_AI_ENABLED);
		SELF_TEST = r.getBoolean("botAiSelfTest", SELF_TEST);
		SELF_TEST_BOTS = r.getInt("botAiSelfTestBots", SELF_TEST_BOTS);
		ASSIST_SELF_TEST = r.getBoolean("botAiAssistSelfTest", ASSIST_SELF_TEST);
		DISCIPLINE_DEFAULT = r.getDouble("disciplineDefault", DISCIPLINE_DEFAULT);
		FOCUS_TTL_MS = r.getInt("focusTtlMs", FOCUS_TTL_MS);
		RETREAT_SAFE_DIST = r.getInt("retreatSafeDist", RETREAT_SAFE_DIST);
		SAFE_POINT_RADIUS = r.getInt("safePointRadius", SAFE_POINT_RADIUS);
		EVENT_LOG_ENABLED = r.getBoolean("eventLogEnabled", EVENT_LOG_ENABLED);
		COMBAT_JOURNAL = r.getBoolean("combatJournal", COMBAT_JOURNAL);
		STAND_KEEP_WARM = r.getBoolean("standKeepWarm", STAND_KEEP_WARM);
		KEEP_WARM_MIN_LEVEL = r.getInt("standKeepWarmMinLevel", KEEP_WARM_MIN_LEVEL);
		loadFightKnobs(r);
		STAND_CLANS = r.getBoolean("standClans", STAND_CLANS);
		LLM_ENABLED = r.getBoolean("llmEnabled", LLM_ENABLED);
		LLM_BASE_URL = r.getString("llmBaseUrl", LLM_BASE_URL);
		LLM_API_KEY = r.getString("llmApiKey", LLM_API_KEY);
		LLM_TIMEOUT_MS = r.getInt("llmTimeoutMs", LLM_TIMEOUT_MS);
		LLM_EXECUTOR_THREADS = r.getInt("llmExecutorThreads", LLM_EXECUTOR_THREADS);
		EVENT_LOG_MAX_BYTES = r.getInt("eventLogMaxBytes", EVENT_LOG_MAX_BYTES);
		LOOT_RADIUS = r.getInt("lootRadius", LOOT_RADIUS);
		PK_KARMA_THRESHOLD = r.getInt("pkKarmaThreshold", PK_KARMA_THRESHOLD);
		PARTY_MIN_LEVEL = r.getInt("partyMinLevel", PARTY_MIN_LEVEL);
		GOAL_REEVAL_SEC = r.getInt("goalReevalSec", GOAL_REEVAL_SEC);
		GEAR_UP_SCORE = r.getDouble("gearUpScore", GEAR_UP_SCORE);
		GEAR_UP_ADENA_DEFICIT_PCT = r.getInt("gearUpAdenaDeficitPct", GEAR_UP_ADENA_DEFICIT_PCT);
		TRADE_INVENTORY_PCT = r.getInt("tradeInventoryPct", TRADE_INVENTORY_PCT);
		AVENGE_GRUDGE_MIN = r.getInt("avengeGrudgeMin", AVENGE_GRUDGE_MIN);
		SPOT_COMPETITION_WEIGHT = r.getDouble("spotCompetitionWeight", SPOT_COMPETITION_WEIGHT);
		SPOT_DISTANCE_WEIGHT = r.getDouble("spotDistanceWeight", SPOT_DISTANCE_WEIGHT);
		TRAVEL_WALK_MAX = r.getInt("travelWalkMax", TRAVEL_WALK_MAX);
		PURSUIT_COOLDOWN_MS = r.getLong("pursuitCooldownMs", PURSUIT_COOLDOWN_MS);
		PURSUIT_CHAIN_MAX_MS = r.getLong("pursuitChainMaxMs", PURSUIT_CHAIN_MAX_MS);
		ZONE_RADIUS = r.getInt("zoneRadius", ZONE_RADIUS);
		PRESENCE_TTL_SEC = r.getInt("presenceTtlSec", PRESENCE_TTL_SEC);
		INTEL_DELAY_SEC = r.getInt("intelDelaySec", INTEL_DELAY_SEC);
		PRESENCE_HEARTBEAT_SEC = r.getInt("presenceHeartbeatSec", PRESENCE_HEARTBEAT_SEC);
		SHARD_COUNT = r.getInt("shardCount", SHARD_COUNT);
		L0_PERIOD_MS = r.getInt("l0PeriodMs", L0_PERIOD_MS);
		L0_IDLE_PERIOD_MS = r.getInt("l0IdlePeriodMs", L0_IDLE_PERIOD_MS);
		L0_BUDGET_MS = r.getInt("l0BudgetMs", L0_BUDGET_MS);
		L0_IDLE_BUDGET_MS = r.getInt("l0IdleBudgetMs", L0_IDLE_BUDGET_MS);
		L1_PERIOD_MS = r.getInt("l1PeriodMs", L1_PERIOD_MS);
		L1_IDLE_PERIOD_MS = r.getInt("l1IdlePeriodMs", L1_IDLE_PERIOD_MS);
		L2_PERIOD_MS = r.getInt("l2PeriodMs", L2_PERIOD_MS);
		L2_IDLE_PERIOD_MS = r.getInt("l2IdlePeriodMs", L2_IDLE_PERIOD_MS);
		ATTENTION_RADIUS = r.getInt("attentionRadius", ATTENTION_RADIUS);
		MAX_CONSECUTIVE_FAILS = r.getInt("maxConsecutiveFails", MAX_CONSECUTIVE_FAILS);

		W_THREAT = r.getDouble("w_threat", W_THREAT);
		W_FOCUS = r.getDouble("w_focus", W_FOCUS);
		W_DIST = r.getDouble("w_dist", W_DIST);
		W_LOWHP = r.getDouble("w_lowhp", W_LOWHP);
		W_GRUDGE = r.getDouble("w_grudge", W_GRUDGE);
		W_CALL = r.getDouble("w_call", W_CALL);
		KITE_MIN_RANGE = r.getInt("kiteMinRange", KITE_MIN_RANGE);
		KITE_SAFE_RANGE = r.getInt("kiteSafeRange", KITE_SAFE_RANGE);
		HEAL_START_PCT = r.getInt("healStartPct", HEAL_START_PCT);
		HEAL_STOP_PCT = r.getInt("healStopPct", HEAL_STOP_PCT);
		RETREAT_HP_PCT = r.getInt("retreatHpPct", RETREAT_HP_PCT);
		RETREAT_ENEMY_ADVANTAGE = r.getDouble("retreatEnemyAdvantage", RETREAT_ENEMY_ADVANTAGE);
		RETREAT_ENEMY_SIGHT = r.getInt("retreatEnemySight", RETREAT_ENEMY_SIGHT);
		REGROUP_MIN_ALIVE = r.getInt("regroupMinAlive", REGROUP_MIN_ALIVE);
		OVERKILL_LIMIT = r.getInt("overkillLimit", OVERKILL_LIMIT);
		ENGAGE_JITTER_MIN_MS = r.getInt("engageJitterMinMs", ENGAGE_JITTER_MIN_MS);
		ENGAGE_JITTER_MAX_MS = r.getInt("engageJitterMaxMs", ENGAGE_JITTER_MAX_MS);
		REACTION_DELAY_MIN_MS = r.getInt("reactionDelayMinMs", REACTION_DELAY_MIN_MS);
		REACTION_DELAY_MAX_MS = r.getInt("reactionDelayMaxMs", REACTION_DELAY_MAX_MS);
		POTION_HP_PCT = r.getInt("potionHpPct", POTION_HP_PCT);
		POTION_MP_PCT = r.getInt("potionMpPct", POTION_MP_PCT);

		GRUDGE_HALFLIFE_DAYS = r.getInt("grudgeHalflifeDays", GRUDGE_HALFLIFE_DAYS);
		TENSION_THRESHOLD = r.getInt("tensionThreshold", TENSION_THRESHOLD);
		WAR_DECLARE_THRESHOLD = r.getInt("warDeclareThreshold", WAR_DECLARE_THRESHOLD);
		TENSION_GRUDGE_MULTIPLIER = r.getDouble("tensionGrudgeMultiplier", TENSION_GRUDGE_MULTIPLIER);
		MIN_WAR_MEMBERS = r.getInt("minWarMembers", MIN_WAR_MEMBERS);
		WAR_COOLDOWN_HOURS = r.getInt("warCooldownHours", WAR_COOLDOWN_HOURS);
		ALLIANCE_MAX = r.getInt("allianceMax", ALLIANCE_MAX);
		ALLIANCE_BREAK_COOLDOWN_HOURS = r.getInt("allianceBreakCooldownHours", ALLIANCE_BREAK_COOLDOWN_HOURS);
		VENDETTA_IDLE_HOURS = r.getInt("vendettaIdleHours", VENDETTA_IDLE_HOURS);
		PEACE_GRACE_HOURS = r.getInt("peaceGraceHours", PEACE_GRACE_HOURS);
		ATTRITION_PEACE_THRESHOLD = r.getLong("attritionPeaceThreshold", ATTRITION_PEACE_THRESHOLD);

		COOLDOWN_WAR_REVIEW_MIN = r.getInt("cooldown.warReview", COOLDOWN_WAR_REVIEW_MIN);
		COOLDOWN_POST_BATTLE_MIN = r.getInt("cooldown.postBattle", COOLDOWN_POST_BATTLE_MIN);
		COOLDOWN_DIPLOMACY_MIN = r.getInt("cooldown.diplomacy", COOLDOWN_DIPLOMACY_MIN);
		COOLDOWN_ALLIANCE_MIN = r.getInt("cooldown.alliance", COOLDOWN_ALLIANCE_MIN);
		COOLDOWN_BUDGET_MIN = r.getInt("cooldown.budget", COOLDOWN_BUDGET_MIN);
		COOLDOWN_RECRUIT_MIN = r.getInt("cooldown.recruit", COOLDOWN_RECRUIT_MIN);
		COUNCIL_MAX_PER_DAY = r.getInt("councilMaxPerDay", COUNCIL_MAX_PER_DAY);
		MIN_CONFIDENCE = r.getDouble("minConfidence", MIN_CONFIDENCE);
		MAX_GUARDRAIL_REJECTS_IN_ROW = r.getInt("maxGuardrailRejectsInRow", MAX_GUARDRAIL_REJECTS_IN_ROW);
		LLM_LOCAL_MODEL = r.getString("llm.localModel", LLM_LOCAL_MODEL);
		LLM_API_MODEL = r.getString("llm.apiModel", LLM_API_MODEL);
		LLM_CACHE_TTL_MIN = r.getInt("llm.cacheTtlMin", LLM_CACHE_TTL_MIN);
		LLM_DAILY_TOKEN_BUDGET = r.getLong("llm.dailyTokenBudget", LLM_DAILY_TOKEN_BUDGET);
		LLM_BRIEF_MAX_TOKENS = r.getInt("llm.briefMaxTokens", LLM_BRIEF_MAX_TOKENS);
		LLM_PERSONA_MAX_TOKENS = r.getInt("llm.personaMaxTokens", LLM_PERSONA_MAX_TOKENS);
		LLM_REPLY_MAX_TOKENS = r.getInt("llm.replyMaxTokens", LLM_REPLY_MAX_TOKENS);
		CHAT_REPLIES_PER_HOUR = r.getInt("chat.repliesPerHour", CHAT_REPLIES_PER_HOUR);
		CHAT_LOCAL_ONLY = r.getBoolean("chat.localOnly", CHAT_LOCAL_ONLY);

		CONTEST_DENSITY_THRESHOLD = r.getInt("contestDensityThreshold", CONTEST_DENSITY_THRESHOLD);
		CONTEST_RANGE = r.getInt("contestRange", CONTEST_RANGE);
		CHEST_SHARE_MIN = r.getDouble("chestShareMin", CHEST_SHARE_MIN);
		CHEST_SHARE_MAX = r.getDouble("chestShareMax", CHEST_SHARE_MAX);
		WAR_RESERVE = r.getLong("warReserve", WAR_RESERVE);
		COMPENSATION_COST = r.getLong("compensationCost", COMPENSATION_COST);
		ECONOMY_ENABLED = r.getBoolean("econEnabled", ECONOMY_ENABLED);
		HOT_TRIGGERS_ENABLED = r.getBoolean("hotTriggersEnabled", HOT_TRIGGERS_ENABLED);
		HOT_TRIGGER_BUDGET = r.getInt("hotTriggerBudget", HOT_TRIGGER_BUDGET);
		KPI_TOPUP_FLOOR = r.getDouble("kpiTopupFloor", KPI_TOPUP_FLOOR);
		MERC_REWARD_SHARE_MAX = r.getDouble("mercRewardShareMax", MERC_REWARD_SHARE_MAX);
		PRIME_TIME_START = r.getInt("primeTimeStart", PRIME_TIME_START);
		PRIME_TIME_END = r.getInt("primeTimeEnd", PRIME_TIME_END);
		NIGHT_SLEEP_SHARE = r.getDouble("nightSleepShare", NIGHT_SLEEP_SHARE);

		DIRECTOR_CYCLE_MINUTES = r.getInt("director.cycleMinutes", DIRECTOR_CYCLE_MINUTES);
		GINI_ALERT = r.getDouble("giniAlert", GINI_ALERT);
		GINI_TARGET = r.getDouble("giniTarget", GINI_TARGET);
		POWER_TOP_PERCENTILE = r.getInt("powerTopPercentile", POWER_TOP_PERCENTILE);
		EVENTS_MAX_CONCURRENT = r.getInt("eventsMaxConcurrent", EVENTS_MAX_CONCURRENT);
		MIN_PVP_LEVEL = r.getInt("minPvpLevel", MIN_PVP_LEVEL);
		PLAYER_KILL_SHARE_ALERT = r.getDouble("playerKillShareAlert", PLAYER_KILL_SHARE_ALERT);
		PLAYER_AGGRO_AUTO_REGULATE = r.getBoolean("playerAggroAutoRegulate", PLAYER_AGGRO_AUTO_REGULATE);
		AMBUSH_AGGRESSION_THRESHOLD = r.getDouble("ambushAggressionThreshold", AMBUSH_AGGRESSION_THRESHOLD);
		SPOT_CLAIM_MINUTES = r.getInt("spotClaimMinutes", SPOT_CLAIM_MINUTES);
		SPOT_CONTEST_DENSITY = r.getInt("spotContestDensity", SPOT_CONTEST_DENSITY);
		SPOT_ULTIMATUM_SEC = r.getInt("spotUltimatumSec", SPOT_ULTIMATUM_SEC);
		SPOT_ULTIMATUM_COOLDOWN_SEC = r.getInt("spotUltimatumCooldownSec", SPOT_ULTIMATUM_COOLDOWN_SEC);
		SPOT_CONTEST_UTILITY_BASE = r.getDouble("spotContestUtilityBase", SPOT_CONTEST_UTILITY_BASE);
		CONTEST_PUNISH_RATIO_MAX = r.getDouble("contestPunishRatioMax", CONTEST_PUNISH_RATIO_MAX);
		CONTEST_PUNISH_PROB = r.getDouble("contestPunishProb", CONTEST_PUNISH_PROB);
		CONTEST_PUNISH_HUNT_MIN = r.getInt("contestPunishHuntMin", CONTEST_PUNISH_HUNT_MIN);
		CONTEST_PURGE_ABORT_SEC = r.getInt("contestPurgeAbortSec", CONTEST_PURGE_ABORT_SEC);
		CONTEST_PURGE_COOLDOWN_SEC = r.getInt("contestPurgeCooldownSec", CONTEST_PURGE_COOLDOWN_SEC);
		RB_ZERG_PARTIES = r.getInt("rbZergParties", RB_ZERG_PARTIES);
		RB_HUNT_ENGAGE_DEADLINE_MIN = r.getInt("rbHuntEngageDeadlineMin", RB_HUNT_ENGAGE_DEADLINE_MIN);
		RB_HUNT_TOTAL_CAP_MIN = r.getInt("rbHuntTotalCapMin", RB_HUNT_TOTAL_CAP_MIN);
		HOT_WAKE_GRINDER_KILLS = r.getInt("hotWakeGrinderKills", HOT_WAKE_GRINDER_KILLS);
		MURDERER_ENABLED = r.getBoolean("murdererEnabled", MURDERER_ENABLED);
		MURDERER_LAPSE_MIN = r.getInt("murdererLapseMin", MURDERER_LAPSE_MIN);
		MURDERER_PURSUIT_MAX_SEC = r.getInt("murdererPursuitMaxSec", MURDERER_PURSUIT_MAX_SEC);
		CONTEST_WITHDRAW_BENCH_MIN = r.getInt("contestWithdrawBenchMin", CONTEST_WITHDRAW_BENCH_MIN);
		CONTEST_WITHDRAW_BENCH_STRIKES = r.getInt("contestWithdrawBenchStrikes", CONTEST_WITHDRAW_BENCH_STRIKES);
		CONTEST_WITHDRAW_MIGRATE = r.getInt("contestWithdrawMigrate", CONTEST_WITHDRAW_MIGRATE);
		RB_HUNT_ENABLED = r.getBoolean("rbHuntEnabled", RB_HUNT_ENABLED);
		RB_HUNT_MIN_MEMBERS = r.getInt("rbHuntMinMembers", RB_HUNT_MIN_MEMBERS);
		RB_HUNT_RADIUS = r.getInt("rbHuntRadius", RB_HUNT_RADIUS);
		RB_HUNT_MAX_PARTIES = r.getInt("rbHuntMaxParties", RB_HUNT_MAX_PARTIES);
		RB_HUNT_COOLDOWN_MIN = r.getInt("rbHuntCooldownMin", RB_HUNT_COOLDOWN_MIN);
		RB_HUNT_SCAN_SEC = r.getInt("rbHuntScanSec", RB_HUNT_SCAN_SEC);
		RB_HUNT_MAX_CONCURRENT = r.getInt("rbHuntMaxConcurrent", RB_HUNT_MAX_CONCURRENT);
		EPIC_HUNT_ENABLED = r.getBoolean("epicHuntEnabled", EPIC_HUNT_ENABLED);
		EPIC_MAX_PARTIES = r.getInt("epicMaxParties", EPIC_MAX_PARTIES);
		EPIC_HUNT_RADIUS = r.getInt("epicHuntRadius", EPIC_HUNT_RADIUS);
		EPIC_STAND_SPAWN = r.getBoolean("epicStandSpawn", EPIC_STAND_SPAWN);
		MASS_BATTLE_ENABLED = r.getBoolean("massBattleEnabled", MASS_BATTLE_ENABLED);
		MASS_BATTLE_COOLDOWN_MIN = r.getInt("massBattleCooldownMin", MASS_BATTLE_COOLDOWN_MIN);
		MASS_BATTLE_MIN_PARTIES = r.getInt("massBattleMinParties", MASS_BATTLE_MIN_PARTIES);
		WAVE_DELAY_SEC = r.getInt("waveDelaySec", WAVE_DELAY_SEC);
		MASS_BATTLE_WINDOW_MIN = r.getInt("massBattleWindowMin", MASS_BATTLE_WINDOW_MIN);
		MASS_STAND_PRIME = r.getBoolean("massStandPrime", MASS_STAND_PRIME);
		FACTION_AXIS_ENABLED = r.getBoolean("factionAxisEnabled", FACTION_AXIS_ENABLED);
		FACTION_GRUDGE_BOOST = r.getInt("factionGrudgeBoost", FACTION_GRUDGE_BOOST);
		MERC_REWARD_MIN = r.getLong("mercRewardMin", MERC_REWARD_MIN);
		MERC_CONTRACT_TTL_MIN = r.getInt("mercContractTtlMin", MERC_CONTRACT_TTL_MIN);
		MERC_MAX_JOINS_PER_DAY = r.getInt("mercMaxJoinsPerDay", MERC_MAX_JOINS_PER_DAY);
		MERC_STAND_PRIME = r.getBoolean("mercStandPrime", MERC_STAND_PRIME);
		ACTIVITY_WINDOWS_ENABLED = r.getBoolean("activityWindows", ACTIVITY_WINDOWS_ENABLED);
		GEO_HEALER_ENABLED = r.getBoolean("geoHealerEnabled", GEO_HEALER_ENABLED);
		GEO_HEALER_PERIOD_SEC = r.getInt("geoHealerPeriodSec", GEO_HEALER_PERIOD_SEC);
		GEO_STUCK_WINDOW_SEC = r.getInt("geoStuckWindowSec", GEO_STUCK_WINDOW_SEC);
		GEO_STUCK_MIN_DELTA = r.getInt("geoStuckMinDelta", GEO_STUCK_MIN_DELTA);
		GEO_SPOT_BLACKLIST_MIN = r.getInt("geoSpotBlacklistMin", GEO_SPOT_BLACKLIST_MIN);
		GEO_DEMOTE_STRIKES = r.getInt("geoDemoteStrikes", GEO_DEMOTE_STRIKES);
		GEO_STUCK_TTL_MIN = r.getInt("geoStuckTtlMin", GEO_STUCK_TTL_MIN);
		PVP_VICTIM_MIGRATE_DEATHS = r.getInt("pvpVictimMigrateDeaths", PVP_VICTIM_MIGRATE_DEATHS);
		PVP_VICTIM_CAMP_WINDOW_MIN = r.getInt("pvpVictimCampWindowMin", PVP_VICTIM_CAMP_WINDOW_MIN);
		PVP_VICTIM_CLUSTER_RADIUS = r.getInt("pvpVictimClusterRadius", PVP_VICTIM_CLUSTER_RADIUS);
		PVP_SOLO_PRESSURE_PARTIES = r.getInt("pvpSoloPressureParties", PVP_SOLO_PRESSURE_PARTIES);
		GEO_DEMOTE_BENCH_MIN = r.getInt("geoDemoteBenchMin", GEO_DEMOTE_BENCH_MIN);
		ANCHOR_BENCH_RETRY_MIN = r.getInt("anchorBenchRetryMin", ANCHOR_BENCH_RETRY_MIN);
		GEO_HEALER_TELEPORT = r.getBoolean("geoHealerTeleport", GEO_HEALER_TELEPORT);
		TRAVEL_GK = r.getBoolean("travelGk", TRAVEL_GK);
		AMBUSH_COOLDOWN_MIN = r.getInt("ambushCooldownMin", AMBUSH_COOLDOWN_MIN);
		BAND_PROXIMITY_AMBUSH = r.getInt("bandProximityAmbush", BAND_PROXIMITY_AMBUSH);
		PK_HUNT_PER_PARTY_PER_HOUR = r.getDouble("pkHuntPerPartyPerHour", PK_HUNT_PER_PARTY_PER_HOUR);
		PK_HUNT_AGGRESSION_MIN = r.getDouble("pkHuntAggressionMin", PK_HUNT_AGGRESSION_MIN);
		PK_HUNT_COOLDOWN_MIN = r.getInt("pkHuntCooldownMin", PK_HUNT_COOLDOWN_MIN);
		PK_HUNT_MAX_PATROLS = r.getInt("pkHuntMaxPatrols", PK_HUNT_MAX_PATROLS);
		PK_HUNT_WINDOW_MIN = r.getInt("pkHuntWindowMin", PK_HUNT_WINDOW_MIN);
		PK_KARMA_AWARENESS = r.getBoolean("pkKarmaAwareness", PK_KARMA_AWARENESS);
		SNOWBALL_TOP_HOURS = r.getInt("snowballTopHours", SNOWBALL_TOP_HOURS);

		KPI_PVP_INCIDENTS_PER_HOUR = r.getInt("kpi.pvpIncidentsPerHour", KPI_PVP_INCIDENTS_PER_HOUR);
		KPI_PVP_INCIDENTS_LOW_TIER_PER_HOUR = r.getInt("kpi.pvpIncidentsLowTierPerHour", KPI_PVP_INCIDENTS_LOW_TIER_PER_HOUR);
		KPI_PK_SKIRMISHES_PER_DAY = r.getInt("kpi.pkSkirmishesPerDay", KPI_PK_SKIRMISHES_PER_DAY);
		KPI_MASS_BATTLES_PER_DAY = r.getInt("kpi.massBattlesPerDay", KPI_MASS_BATTLES_PER_DAY);
		KPI_MEDIAN_MASS_BATTLE_SIZE = r.getInt("kpi.medianMassBattleSize", KPI_MEDIAN_MASS_BATTLE_SIZE);
		KPI_ACTIVE_WARS_MIN = r.getInt("kpi.activeWarsMin", KPI_ACTIVE_WARS_MIN);
		KPI_ACTIVE_WARS_MAX = r.getInt("kpi.activeWarsMax", KPI_ACTIVE_WARS_MAX);
		KPI_TOKENS_PER_DECISION = r.getInt("kpi.tokensPerDecision", KPI_TOKENS_PER_DECISION);
		KPI_P95_L0_MS = r.getInt("kpi.p95L0Ms", KPI_P95_L0_MS);
		KPI_CPU_MAX = r.getDouble("kpi.cpuMax", KPI_CPU_MAX);
		KPI_BOTS_STABILITY = r.getDouble("kpi.botsStability", KPI_BOTS_STABILITY);
		KPI_PLAYER_KILL_SHARE_ALERT = r.getDouble("kpi.playerKillShareAlert", KPI_PLAYER_KILL_SHARE_ALERT);

		ZONE_CAPACITY = r.getInt("zoneCapacity", ZONE_CAPACITY);
		MIN_PARTIES_PER_BAND = r.getInt("minPartiesPerBand", MIN_PARTIES_PER_BAND);
		LONELY_PARTY_MINUTES = r.getInt("lonelyPartyMinutes", LONELY_PARTY_MINUTES);
		PURSUIT_MAX_SEC = r.getInt("pursuitMaxSec", PURSUIT_MAX_SEC);
		KPI_ENCOUNTER_RATE_PER_BAND = r.getInt("kpi.encounterRatePerBand", KPI_ENCOUNTER_RATE_PER_BAND);
		KPI_ZONE_PARTY_DENSITY = r.getInt("kpi.zonePartyDensity", KPI_ZONE_PARTY_DENSITY);
		KPI_ASSEMBLY_TIME_MIN = r.getInt("kpi.assemblyTimeMin", KPI_ASSEMBLY_TIME_MIN);

		EVENT_RING_BUFFER_SIZE = r.getInt("eventRingBufferSize", EVENT_RING_BUFFER_SIZE);
		EVENT_PUBLISH_BUDGET_MS = r.getDouble("eventPublishBudgetMs", EVENT_PUBLISH_BUDGET_MS);
		EVENT_FEED_LATENCY_MS = r.getInt("eventFeedLatencyMs", EVENT_FEED_LATENCY_MS);
		MASS_BATTLE_SUMMARY_SEC = r.getInt("massBattleSummarySec", MASS_BATTLE_SUMMARY_SEC);
		EVENT_BURST_PER_MIN = r.getInt("eventBurstPerMin", EVENT_BURST_PER_MIN);
		EVENTS_DROPPED_ALERT = r.getInt("eventsDroppedAlert", EVENTS_DROPPED_ALERT);

		SPOT_WEIGHTS.clear();
		SPOT_WEIGHTS.put("ruins-of-agony", r.getDouble("spotWeights.ruins-of-agony", 0.35));
		SPOT_WEIGHTS.put("wastelands", r.getDouble("spotWeights.wastelands", 0.35));
		SPOT_WEIGHTS.put("partisan-hideaway", r.getDouble("spotWeights.partisan-hideaway", 0.45));
		SPOT_WEIGHTS.put("death-pass", r.getDouble("spotWeights.death-pass", 0.40));
		SPOT_WEIGHTS.put("cruma-tower", r.getDouble("spotWeights.cruma-tower", 0.55));
		SPOT_WEIGHTS.put("execution-grounds", r.getDouble("spotWeights.execution-grounds", 0.50));
		SPOT_WEIGHTS.put("ant-nest", r.getDouble("spotWeights.ant-nest", 0.50));
		SPOT_WEIGHTS.put("dragon-valley", r.getDouble("spotWeights.dragon-valley", 0.50));
		SPOT_WEIGHTS.put("forest-of-mirrors", r.getDouble("spotWeights.forest-of-mirrors", 0.50));
		SPOT_WEIGHTS.put("tower-of-insolence", r.getDouble("spotWeights.tower-of-insolence", 0.55));
		SPOT_WEIGHTS.put("giants-cave", r.getDouble("spotWeights.giants-cave", 0.60));
		SPOT_WEIGHTS.put("cemetery", r.getDouble("spotWeights.cemetery", 0.50));
		SPOT_WEIGHTS.put("ancient-battleground", r.getDouble("spotWeights.ancient-battleground", 0.50));
		SPOT_WEIGHTS.put("ketra-orc-outpost", r.getDouble("spotWeights.ketra-orc-outpost", 0.80));
		SPOT_WEIGHTS.put("varka-silenos-outpost", r.getDouble("spotWeights.varka-silenos-outpost", 0.80));
		SPOT_WEIGHTS.put("valley-of-saints", r.getDouble("spotWeights.valley-of-saints", 1.00));
		SPOT_WEIGHTS.put("imperial-tomb", r.getDouble("spotWeights.imperial-tomb", 1.00));
		SPOT_WEIGHTS.put("forge-of-the-gods", r.getDouble("spotWeights.forge-of-the-gods", 0.90));
		SPOT_WEIGHTS.put("monastery-of-silence", r.getDouble("spotWeights.monastery-of-silence", 0.80));
		SPOT_WEIGHTS.put("blazing-swamp", r.getDouble("spotWeights.blazing-swamp", 0.80));
		SPOT_WEIGHTS.put("hot-springs", r.getDouble("spotWeights.hot-springs", 0.70));
		SPOT_WEIGHTS.put("swamp-of-screams", r.getDouble("spotWeights.swamp-of-screams", 0.60));
	}
}
