package com.livingworlds.botai.director;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wi 5.8: cold->hot trigger decisions (TDD owner decision, 7 of 17). Game-free
 * core: the stand wiring feeds facts and executes the returned requests via
 * PhantomManager.setBotHot; nobody bypasses the hot-slot budget.
 */
public final class HotTriggers
{
	/** One wake-up request. */
	public static final class HotRequest
	{
		public final String bot;
		public final String reason;
		final int ordinalIndex;

		HotRequest(String bot, String reason, int ordinalIndex)
		{
			this.bot = bot;
			this.reason = reason;
			this.ordinalIndex = ordinalIndex;
		}
	}

	/** Facts the orchestrator collects per cycle. */
	public static final class Facts
	{
		// WAR_RESERVE
		public int warCallShortage = 0;
		public List<String> warReserveBots = List.of();
		// RAID_CALL
		public int raidBossId = 0;
		public List<String> raidCandidates = List.of();
		// ECONOMY_CALL
		public boolean chestStarvedInWar = false;
		public List<String> economyFarmers = List.of();
		// AVENGE
		public List<String> avengeBotIds = List.of();
		// ZONE_HANDOFF
		public List<String> zoneWarmBots = List.of();
		// TIER_RITUAL
		public List<String> tierRitualBots = List.of();
		// KPI_TOPUP
		public boolean kpiStarved = false;
		public List<String> kpiTopupBots = List.of();
	}

	private static final String[] PRIORITY =
	{
		"WAR_RESERVE", "AVENGE", "RAID_CALL", "KPI_TOPUP", "ECONOMY_CALL", "ZONE_HANDOFF", "TIER_RITUAL"
	};

	private final int _budget;
	private final Map<String, Long> _lastHotMs = new HashMap<>();
	private static final long BOT_COOLDOWN_MS = 10 * 60_000L;

	public HotTriggers(int budgetPerCycle)
	{
		_budget = Math.max(1, budgetPerCycle);
	}

	public List<HotRequest> decide(Facts f, long nowMs)
	{
		// §10 map-growth: a stamp older than its own cooldown is dead weight
		// (the bot is re-eligible anyway) — prune it in passing.
		_lastHotMs.values().removeIf(last -> (nowMs - last.longValue()) >= BOT_COOLDOWN_MS);
		final List<HotRequest> queue = new ArrayList<>();
		int idx = 0;
		for (String reason : PRIORITY)
		{
			for (String bot : botsFor(reason, f))
			{
				queue.add(new HotRequest(bot, reason, idx++));
			}
		}
		final List<HotRequest> out = new ArrayList<>();
		for (HotRequest r : queue)
		{
			if (out.size() >= _budget)
			{
				break;
			}
			final Long last = _lastHotMs.get(r.bot);
			if ((last != null) && ((nowMs - last) < BOT_COOLDOWN_MS))
			{
				continue;
			}
			_lastHotMs.put(r.bot, nowMs);
			out.add(r);
		}
		return out;
	}

	private static List<String> botsFor(String reason, Facts f)
	{
		switch (reason)
		{
			case "WAR_RESERVE":
				return f.warCallShortage > 0 ? f.warReserveBots : List.of();
			case "RAID_CALL":
				return f.raidBossId > 0 ? f.raidCandidates : List.of();
			case "ECONOMY_CALL":
				return f.chestStarvedInWar ? f.economyFarmers : List.of();
			case "AVENGE":
				return f.avengeBotIds;
			case "ZONE_HANDOFF":
				return f.zoneWarmBots;
			case "TIER_RITUAL":
				return f.tierRitualBots;
			case "KPI_TOPUP":
				return f.kpiStarved ? f.kpiTopupBots : List.of();
			default:
				return List.of();
		}
	}
}
