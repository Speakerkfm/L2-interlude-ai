package com.livingworlds.botai.social;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.LongSupplier;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 3.3: per-clan decision-point bookkeeping (§7.2): point cooldowns, the
 * daily cap and the two-bad-replies streak that forces fallback for one
 * cycle. Clock injectable; in-memory (a restart forgives — acceptable for
 * an advisory cadence).
 */
public final class CouncilLedger
{
	private static final class State
	{
		long lastCallMs = Long.MIN_VALUE;
		int callsToday;
		long dayFloor;
		int badStreak;
	}

	private final Map<Integer, State> _clans = new ConcurrentHashMap<>();
	private volatile LongSupplier _clock;

	public CouncilLedger(LongSupplier clock)
	{
		_clock = clock;
	}

	public void clock(LongSupplier clock)
	{
		_clock = clock;
	}

	private static long cooldownMs(String point)
	{
		return switch (point)
		{
			case "WAR_REVIEW" -> BotAiConfig.COOLDOWN_WAR_REVIEW_MIN * 60_000L;
			case "POST_BATTLE_REVIEW" -> BotAiConfig.COOLDOWN_POST_BATTLE_MIN * 60_000L;
			case "DIPLOMACY_REPLY" -> 15 * 60_000L;
			case "ALLIANCE_REVIEW" -> 6 * 3_600_000L;
			case "BUDGET_ALLOC" -> 3_600_000L;
			case "RECRUIT_REVIEW" -> 10 * 60_000L;
			default -> 3_600_000L;
		};
	}

	private static long dayFloor(long ms)
	{
		return (ms / 86_400_000L) * 86_400_000L;
	}

	private State state(int clanId)
	{
		return _clans.computeIfAbsent(clanId, k -> new State());
	}

	public boolean mayCall(int clanId, String point)
	{
		final State s = state(clanId);
		final long now = _clock.getAsLong();
		if (dayFloor(now) != s.dayFloor)
		{
			s.dayFloor = dayFloor(now);
			s.callsToday = 0;
		}
		if (s.callsToday >= BotAiConfig.COUNCIL_MAX_PER_DAY)
		{
			return false;
		}
		return (s.lastCallMs == Long.MIN_VALUE) || ((now - s.lastCallMs) >= cooldownMs(point));
	}

	public void record(int clanId, String point, boolean okReply)
	{
		final State s = state(clanId);
		s.lastCallMs = _clock.getAsLong();
		s.callsToday++;
		s.badStreak = okReply ? 0 : (s.badStreak + 1);
	}

	/** §7.4.7: two malformed replies in a row force the next cycle offline. */
	public boolean forcedFallback(int clanId)
	{
		return state(clanId).badStreak >= 2;
	}
}
