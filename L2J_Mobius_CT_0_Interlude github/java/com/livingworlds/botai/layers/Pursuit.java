package com.livingworlds.botai.layers;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §9.8.2 pursuit (Wi 1.6): a target that left the knownlist is chased toward
 * its last seen position for at most {@code pursuitMaxSec}; then the bot
 * breaks the chase off "like a player" and the next scoring target takes
 * over. Pure decision — positions and clocks live in the adapter.
 */
public final class Pursuit
{
	public enum Verdict
	{
		CONTINUE,
		BREAK
	}

	private Pursuit()
	{
	}

	/**
	 * @param targetVisible the intended target is in the knownlist right now
	 * @param pursuing      a chase is in progress (last-seen position known)
	 * @param elapsedMs     time since the target was last seen
	 */
	public static Verdict decide(boolean targetVisible, boolean pursuing, long elapsedMs, int maxSec)
	{
		if (targetVisible)
		{
			return Verdict.CONTINUE;
		}
		if (!pursuing)
		{
			return Verdict.BREAK; // nothing seen, nothing chased
		}
		return (elapsedMs < (maxSec * 1000L)) ? Verdict.CONTINUE : Verdict.BREAK;
	}

	/** Whether a chase started at {@code startedAtMs} is still within budget. */
	public static boolean alive(long startedAtMs, long nowMs, int maxSec)
	{
		if (maxSec <= 0)
		{
			return false;
		}
		return (nowMs - startedAtMs) < (maxSec * 1000L);
	}
}
