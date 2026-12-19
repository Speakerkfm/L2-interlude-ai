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
	/** holder party key -> (target bot id -> {hunt expiry ms, started ms}). */
	private static final ConcurrentHashMap<Long, ConcurrentHashMap<Long, long[]>> HUNTS = new ConcurrentHashMap<>();
	/** holder party key -> (hunted anchor -> {purge expiry ms, started ms}). */
	private static final ConcurrentHashMap<Long, ConcurrentHashMap<String, long[]>> LOCATION_HUNTS = new ConcurrentHashMap<>();
	/** M34: target bot id -> no-new-hunt-until ms (a purge that killed nobody). */
	private static final ConcurrentHashMap<Long, Long> TARGET_COOLDOWN = new ConcurrentHashMap<>();
	/** M34: "party|anchor" -> no-new-purge-until ms. */
	private static final ConcurrentHashMap<String, Long> LOCATION_COOLDOWN = new ConcurrentHashMap<>();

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
		// M34: an aborted purge (no kill inside the abort window) cools the
		// same target down — otherwise the demand->withdraw->punish cycle
		// reopens an identical hunt every few minutes forever (Pyrielis & co
		// chased the parked PK Uldil for 15+ minutes across three parties).
		final Long cd = TARGET_COOLDOWN.get(targetBotId);
		if ((cd != null) && (nowMs < cd.longValue()))
		{
			return;
		}
		HUNTS.computeIfAbsent(holderPartyKey, k -> new ConcurrentHashMap<>()).put(targetBotId, new long[]
		{
			nowMs + BotAiConfig.CONTEST_PUNISH_HUNT_MIN * 60_000L, nowMs
		});
	}

	/** @return the holder party still hunts this target (window open). */
	public static boolean huntedBy(long targetBotId, long holderPartyKey, long nowMs)
	{
		final ConcurrentHashMap<Long, long[]> targets = HUNTS.get(holderPartyKey);
		if (targets == null)
		{
			return false;
		}
		final long[] win = targets.get(targetBotId);
		if (win == null)
		{
			return false;
		}
		if (nowMs >= win[0])
		{
			targets.remove(targetBotId); // expired
			return false;
		}
		if ((nowMs - win[1]) >= BotAiConfig.CONTEST_PURGE_ABORT_SEC * 1000L)
		{
			// M34: purge going nowhere — abort and cool the target down.
			targets.remove(targetBotId);
			TARGET_COOLDOWN.put(targetBotId, Long.valueOf(nowMs + BotAiConfig.CONTEST_PURGE_COOLDOWN_SEC * 1000L));
			return false;
		}
		return true;
	}

	/** M34: the victim died — every hunt on it closes as a success. */
	public static void onKill(long victimBotId)
	{
		for (ConcurrentHashMap<Long, long[]> targets : HUNTS.values())
		{
			targets.remove(victimBotId);
		}
		TARGET_COOLDOWN.remove(victimBotId);
	}

	/**
	 * Owner 2026-12-18: a punitive hunt is a location purge — every foreign
	 * player standing on the hunted anchor is a target for the holder party.
	 */
	public static void huntLocation(long holderPartyKey, String anchor, long nowMs)
	{
		final String cdKey = holderPartyKey + "|" + anchor;
		final Long cd = LOCATION_COOLDOWN.get(cdKey);
		if ((cd != null) && (nowMs < cd.longValue()))
		{
			return;
		}
		LOCATION_HUNTS.computeIfAbsent(holderPartyKey, k -> new ConcurrentHashMap<>()).put(anchor, new long[]
		{
			nowMs + BotAiConfig.CONTEST_PUNISH_HUNT_MIN * 60_000L, nowMs
		});
	}

	/** @return the holder party is purging this location right now. */
	public static boolean huntedHere(String anchor, long holderPartyKey, long nowMs)
	{
		final ConcurrentHashMap<String, long[]> hunts = LOCATION_HUNTS.get(holderPartyKey);
		if (hunts == null)
		{
			return false;
		}
		final long[] win = hunts.get(anchor);
		if (win == null)
		{
			return false;
		}
		if (nowMs >= win[0])
		{
			hunts.remove(anchor); // expired
			return false;
		}
		if ((nowMs - win[1]) >= BotAiConfig.CONTEST_PURGE_ABORT_SEC * 1000L)
		{
			// M34: location purge going nowhere — abort and cool down.
			hunts.remove(anchor);
			LOCATION_COOLDOWN.put(holderPartyKey + "|" + anchor, Long.valueOf(nowMs + BotAiConfig.CONTEST_PURGE_COOLDOWN_SEC * 1000L));
			return false;
		}
		return true;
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
		TARGET_COOLDOWN.clear();
		LOCATION_COOLDOWN.clear();
	}
}
