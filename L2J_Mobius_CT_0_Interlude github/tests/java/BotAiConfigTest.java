/*
 * Wi [PHASE-0.6] botai-skeleton acceptance harness (ATDD, §0.2 / Прил. G.2).
 * Convention: standalone main() test, exit 0 = pass (see tests/run_all.sh).
 *
 * Checks:
 *  - BotAiConfig defaults match the TDD Appendix E registry (representative
 *    slice, >= 3 keys per section E.1..E.9);
 *  - values can be overridden from an ini file via ConfigReader;
 *  - spotWeights.<slug> lookup works.
 */
public class BotAiConfigTest
{
	private static int _failures = 0;

	private static void check(String name, Object expected, Object actual)
	{
		final boolean ok = String.valueOf(expected).equals(String.valueOf(actual));
		if (!ok)
		{
			System.out.println("FAIL " + name + ": expected " + expected + ", got " + actual);
			_failures++;
		}
	}

	private static void recursiveDelete(java.io.File dir)
	{
		final java.io.File[] files = dir.listFiles();
		if (files != null)
		{
			for (java.io.File f : files)
			{
				recursiveDelete(f);
			}
		}
		dir.delete();
	}

	public static void main(String[] args) throws Exception
	{
		// Defaults with no ini present (empty path -> ConfigReader logs a warning and keeps defaults).
		com.livingworlds.botai.config.BotAiConfig.load("");

		// E.1 Ticks and performance
		check("E.1 shardCount", 8, com.livingworlds.botai.config.BotAiConfig.SHARD_COUNT);
		check("E.1 l0PeriodMs", 250, com.livingworlds.botai.config.BotAiConfig.L0_PERIOD_MS);
		check("E.1 l0IdlePeriodMs", 500, com.livingworlds.botai.config.BotAiConfig.L0_IDLE_PERIOD_MS);
		check("E.1 l1IdlePeriodMs", 2000, com.livingworlds.botai.config.BotAiConfig.L1_IDLE_PERIOD_MS);
		check("E.1 attentionRadius", 2500, com.livingworlds.botai.config.BotAiConfig.ATTENTION_RADIUS);
		check("E.1 maxConsecutiveFails", 10, com.livingworlds.botai.config.BotAiConfig.MAX_CONSECUTIVE_FAILS);

		// E.2 Combat and coordination
		check("E.2 w_focus", 2.0, com.livingworlds.botai.config.BotAiConfig.W_FOCUS);
		check("E.2 w_call", 1.5, com.livingworlds.botai.config.BotAiConfig.W_CALL);
		check("E.2 kiteMinRange", 300, com.livingworlds.botai.config.BotAiConfig.KITE_MIN_RANGE);
		check("E.2 retreatHpPct", 35, com.livingworlds.botai.config.BotAiConfig.RETREAT_HP_PCT);
		check("E.2 overkillLimit", 3, com.livingworlds.botai.config.BotAiConfig.OVERKILL_LIMIT);
		check("E.2 engageJitterMinMs", 200, com.livingworlds.botai.config.BotAiConfig.ENGAGE_JITTER_MIN_MS);
		check("E.2 reactionDelayMaxMs", 400, com.livingworlds.botai.config.BotAiConfig.REACTION_DELAY_MAX_MS);

		// E.3 Grudges, wars, alliances
		check("E.3 grudgeHalflifeDays", 3, com.livingworlds.botai.config.BotAiConfig.GRUDGE_HALFLIFE_DAYS);
		check("E.3 warDeclareThreshold", 40, com.livingworlds.botai.config.BotAiConfig.WAR_DECLARE_THRESHOLD);
		check("E.3 minWarMembers", 15, com.livingworlds.botai.config.BotAiConfig.MIN_WAR_MEMBERS);
		check("E.3 vendettaIdleHours", 48, com.livingworlds.botai.config.BotAiConfig.VENDETTA_IDLE_HOURS);
		check("E.3 attritionPeaceThreshold", 200000L, com.livingworlds.botai.config.BotAiConfig.ATTRITION_PEACE_THRESHOLD);

		// E.4 Council and LLM
		check("E.4 cooldown.warReview", 120, com.livingworlds.botai.config.BotAiConfig.COOLDOWN_WAR_REVIEW_MIN);
		check("E.4 cooldown.alliance", 360, com.livingworlds.botai.config.BotAiConfig.COOLDOWN_ALLIANCE_MIN);
		check("E.4 councilMaxPerDay", 8, com.livingworlds.botai.config.BotAiConfig.COUNCIL_MAX_PER_DAY);
		check("E.4 minConfidence", 0.5, com.livingworlds.botai.config.BotAiConfig.MIN_CONFIDENCE);
		check("E.4 llm.dailyTokenBudget", 500000L, com.livingworlds.botai.config.BotAiConfig.LLM_DAILY_TOKEN_BUDGET);
		check("E.4 llm.briefMaxTokens", 700, com.livingworlds.botai.config.BotAiConfig.LLM_BRIEF_MAX_TOKENS);
		check("E.4 chat.repliesPerHour", 4, com.livingworlds.botai.config.BotAiConfig.CHAT_REPLIES_PER_HOUR);
		check("E.4 chat.localOnly", true, com.livingworlds.botai.config.BotAiConfig.CHAT_LOCAL_ONLY);

		// E.5 Spots and economy
		check("E.5 contestDensityThreshold", 8, com.livingworlds.botai.config.BotAiConfig.CONTEST_DENSITY_THRESHOLD);
		check("E.5 chestShareMin", 0.10, com.livingworlds.botai.config.BotAiConfig.CHEST_SHARE_MIN);
		check("E.5 warReserve", 100000L, com.livingworlds.botai.config.BotAiConfig.WAR_RESERVE);
		check("E.5 mercRewardShareMax", 0.30, com.livingworlds.botai.config.BotAiConfig.MERC_REWARD_SHARE_MAX);
		check("E.5 primeTimeStart", 18, com.livingworlds.botai.config.BotAiConfig.PRIME_TIME_START);
		check("E.5 nightSleepShare", 0.5, com.livingworlds.botai.config.BotAiConfig.NIGHT_SLEEP_SHARE);

		// E.6 Director and newbie protection
		check("E.6 director.cycleMinutes", 30, com.livingworlds.botai.config.BotAiConfig.DIRECTOR_CYCLE_MINUTES);
		check("E.6 giniAlert", 0.45, com.livingworlds.botai.config.BotAiConfig.GINI_ALERT);
		check("E.6 minPvpLevel", 20, com.livingworlds.botai.config.BotAiConfig.MIN_PVP_LEVEL);
		check("E.6 ambushCooldownMin", 120, com.livingworlds.botai.config.BotAiConfig.AMBUSH_COOLDOWN_MIN);
		check("E.6 pkHuntPerPartyPerHour", 0.15, com.livingworlds.botai.config.BotAiConfig.PK_HUNT_PER_PARTY_PER_HOUR);
		check("E.6 snowballTopHours", 48, com.livingworlds.botai.config.BotAiConfig.SNOWBALL_TOP_HOURS);

		// E.7 KPI targets
		check("E.7 kpi.pvpIncidentsPerHour", 10, com.livingworlds.botai.config.BotAiConfig.KPI_PVP_INCIDENTS_PER_HOUR);
		check("E.7 kpi.massBattlesPerDay", 12, com.livingworlds.botai.config.BotAiConfig.KPI_MASS_BATTLES_PER_DAY);
		check("E.7 kpi.tokensPerDecision", 2000, com.livingworlds.botai.config.BotAiConfig.KPI_TOKENS_PER_DECISION);
		check("E.7 kpi.p95L0Ms", 8, com.livingworlds.botai.config.BotAiConfig.KPI_P95_L0_MS);
		check("E.7 kpi.botsStability", 0.98, com.livingworlds.botai.config.BotAiConfig.KPI_BOTS_STABILITY);

		// E.8 Zone convergence
		check("E.8 zoneRadius", 1500, com.livingworlds.botai.config.BotAiConfig.ZONE_RADIUS);
		check("E.8 zoneCapacity", 2, com.livingworlds.botai.config.BotAiConfig.ZONE_CAPACITY);
		check("E.8 intelDelaySec", 60, com.livingworlds.botai.config.BotAiConfig.INTEL_DELAY_SEC);
		check("E.8 minPartiesPerBand", 6, com.livingworlds.botai.config.BotAiConfig.MIN_PARTIES_PER_BAND);
		check("E.8 battleStartRadius", 1200, com.livingworlds.botai.config.BotAiConfig.BATTLE_START_RADIUS);
		check("E.8 pursuitMaxSec", 10, com.livingworlds.botai.config.BotAiConfig.PURSUIT_MAX_SEC);
		check("E.8 kpi.assemblyTimeMin", 15, com.livingworlds.botai.config.BotAiConfig.KPI_ASSEMBLY_TIME_MIN);

		// E.9 World chronicle
		check("E.9 eventRingBufferSize", 1000, com.livingworlds.botai.config.BotAiConfig.EVENT_RING_BUFFER_SIZE);
		check("E.9 eventPublishBudgetMs", 0.1, com.livingworlds.botai.config.BotAiConfig.EVENT_PUBLISH_BUDGET_MS);
		check("E.9 eventFeedLatencyMs", 1000, com.livingworlds.botai.config.BotAiConfig.EVENT_FEED_LATENCY_MS);
		check("E.9 eventBurstPerMin", 30, com.livingworlds.botai.config.BotAiConfig.EVENT_BURST_PER_MIN);
		check("E.9 eventsDroppedAlert", 0, com.livingworlds.botai.config.BotAiConfig.EVENTS_DROPPED_ALERT);

		// spotWeights lookup
		check("E.5 spotWeights.valley-of-saints", 1.0, com.livingworlds.botai.config.BotAiConfig.spotWeight("valley-of-saints"));
		check("E.5 spotWeights.ruins-of-agony", 0.35, com.livingworlds.botai.config.BotAiConfig.spotWeight("ruins-of-agony"));
		check("E.5 spotWeights.unknown-default", 0.5, com.livingworlds.botai.config.BotAiConfig.spotWeight("no-such-spot"));

		// Override from a temp ini. load() prefixes "./" (server CWD convention), so the
		// base dir must be RELATIVE — an absolute path would become "./<abs>" and miss.
		final java.nio.file.Path base = java.nio.file.Files.createTempDirectory(java.nio.file.Path.of("."), "botai-override");
		java.nio.file.Files.createDirectories(base.resolve("Custom"));
		java.nio.file.Files.write(base.resolve("Custom").resolve("BotAi.ini"), "shardCount = 4\nminPvpLevel = 25\nspotWeights.wastelands = 0.9\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
		com.livingworlds.botai.config.BotAiConfig.load(base.toString());
		recursiveDelete(base.toFile());
		check("override shardCount", 4, com.livingworlds.botai.config.BotAiConfig.SHARD_COUNT);
		check("override minPvpLevel", 25, com.livingworlds.botai.config.BotAiConfig.MIN_PVP_LEVEL);
		check("override spotWeights.wastelands", 0.9, com.livingworlds.botai.config.BotAiConfig.spotWeight("wastelands"));
		check("override keeps other defaults", 250, com.livingworlds.botai.config.BotAiConfig.L0_PERIOD_MS);

		if (_failures == 0)
		{
			System.out.println("BotAiConfigTest passed");
			return;
		}
		System.out.println("BotAiConfigTest FAILED: " + _failures + " check(s)");
		System.exit(1);
	}
}
