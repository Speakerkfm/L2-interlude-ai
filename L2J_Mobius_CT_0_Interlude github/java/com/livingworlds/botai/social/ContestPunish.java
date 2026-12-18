package com.livingworlds.botai.social;

import java.util.concurrent.ConcurrentHashMap;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Owner request 2026-12-18: what the spot holder does about weak ultimatums.
 *
 * A stream of far weaker demanders kept arriving at the best anchor of the
 * level band (83% of ultimatums at ratio < 0.7): each demanded once, withdrew
 * and left, but new ones replaced them. Two levers:
 *  1. every WITHDRAW strikes the anchor globally — {@link #CONTEST_WITHDRAW_BENCH_STRIKES}
 *     strikes inside the bench window put the anchor off-limits for everyone
 *     for a while, diverting the stream to other anchors of the band;
 *  2. with {@link BotAiConfig#CONTEST_PUNISH_PROB} the holder answers a weak
 *     demand with a punitive PK hunt: the demander becomes a legal-free
 *     (white) target for the holder party for the hunt window — deliberate
 *     aggression, karma on the killers, exactly like Wi 4.4 patrols.
 */
public final class ContestPunish
{
	/** holder party key -> (target bot id -> hunt expiry ms). */
	private static final ConcurrentHashMap<Long, ConcurrentHashMap<Long, Long>> HUNTS = new ConcurrentHashMap<>();
	/** holder party key -> (hunted anchor -> purge expiry ms). */
	private static final ConcurrentHashMap<Long, ConcurrentHashMap<String, Long>> LOCATION_HUNTS = new ConcurrentHashMap<>();

	/** anchor -> timestamps of recent weak withdrawals. */
	private static final ConcurrentHashMap<String, java.util.ArrayDeque<Long>> WITHDRAWALS = new ConcurrentHashMap<>();

	/** anchor -> bench expiry ms (set when strikes accumulate). */
	private static final ConcurrentHashMap<String, Long> BENCHED_UNTIL = new ConcurrentHashMap<>();

	private ContestPunish()
	{
	}

	/**
	 * @param strengthRatio demander party power vs holder
	 * @param rnd           probability roll [0..1)
	 * @return the holder punishes this weak demand with a PK hunt
	 */
	public static boolean shouldPunish(double strengthRatio, java.util.function.DoubleSupplier rnd)
	{
		if (strengthRatio > BotAiConfig.CONTEST_PUNISH_RATIO_MAX)
		{
			return false;
		}
		return rnd.getAsDouble() < BotAiConfig.CONTEST_PUNISH_PROB;
	}

	public static void hunt(long holderPartyKey, long targetBotId, long nowMs)
	{
		HUNTS.computeIfAbsent(holderPartyKey, k -> new ConcurrentHashMap<>()).put(targetBotId, nowMs + BotAiConfig.CONTEST_PUNISH_HUNT_MIN * 60_000L);
	}

	/** @return the holder party still hunts this target (window open). */
	public static boolean huntedBy(long targetBotId, long holderPartyKey, long nowMs)
	{
		final ConcurrentHashMap<Long, Long> targets = HUNTS.get(holderPartyKey);
		if (targets == null)
		{
			return false;
		}
		final Long until = targets.get(targetBotId);
		return (until != null) && (nowMs < until);
	}

	/**
	 * Owner 2026-12-18: a punitive hunt is a location purge — every foreign
	 * player standing on the hunted anchor is a target for the holder party.
	 */
	public static void huntLocation(long holderPartyKey, String anchor, long nowMs)
	{
		LOCATION_HUNTS.computeIfAbsent(holderPartyKey, k -> new ConcurrentHashMap<>()).put(anchor, nowMs + BotAiConfig.CONTEST_PUNISH_HUNT_MIN * 60_000L);
	}

	/** @return the holder party is purging this location right now. */
	public static boolean huntedHere(String anchor, long holderPartyKey, long nowMs)
	{
		final ConcurrentHashMap<String, Long> hunts = LOCATION_HUNTS.get(holderPartyKey);
		if (hunts == null)
		{
			return false;
		}
		final Long until = hunts.get(anchor);
		return (until != null) && (nowMs < until);
	}

	public static void withdrawStrike(String anchor, long nowMs)
	{
		final java.util.ArrayDeque<Long> ts = WITHDRAWALS.computeIfAbsent(anchor, k -> new java.util.ArrayDeque<>());
		synchronized (ts)
		{
			final long windowMs = BotAiConfig.CONTEST_WITHDRAW_BENCH_MIN * 60_000L;
			while (!ts.isEmpty() && (nowMs - ts.peekFirst() >= windowMs))
			{
				ts.pollFirst(); // old strikes decay with the window
			}
			ts.addLast(nowMs);
			if (ts.size() >= BotAiConfig.CONTEST_WITHDRAW_BENCH_STRIKES)
			{
				BENCHED_UNTIL.put(anchor, nowMs + windowMs);
				ts.clear();
			}
		}
	}

	public static boolean withdrawBenched(String anchor, long nowMs)
	{
		final Long until = BENCHED_UNTIL.get(anchor);
		return (until != null) && (nowMs < until);
	}

	public static void clearForTest()
	{
		HUNTS.clear();
		LOCATION_HUNTS.clear();
		WITHDRAWALS.clear();
		BENCHED_UNTIL.clear();
	}
}
