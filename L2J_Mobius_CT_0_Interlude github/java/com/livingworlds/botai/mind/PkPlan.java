package com.livingworlds.botai.mind;

import java.util.List;
import java.util.Map;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 4.4 (§9.6): game-free PK-hunt planning. Roll the patrol, pick the
 * anchor by foreign presence, gate the victims. Deterministic, no LLM (§7.6).
 */
public final class PkPlan
{
	/** Anchor option distilled for planning (tier window + position). */
	public record AnchorOpt(String name, int minLevel, int maxLevel, int x, int y)
	{
	}

	private PkPlan()
	{
	}

	/**
	 * Patrol roll: aggression gate, then a per-minute Bernoulli against the
	 * hourly rate (rate 1.0 fires within the hour; 0 never does).
	 *
	 * @param minute    monotonic minute slot (seed basis)
	 * @param patrolsNow current concurrent patrols (cap gate)
	 * @param ratePerHour stand lever raises this above the 0.15 prod default
	 */
	public static boolean shouldPatrol(double aggression, long partyKey, int minute, int patrolsNow, double ratePerHour)
	{
		if (aggression < BotAiConfig.PK_HUNT_AGGRESSION_MIN)
		{
			return false;
		}
		if (patrolsNow >= BotAiConfig.PK_HUNT_MAX_PATROLS)
		{
			return false;
		}
		final double perMinute = ratePerHour / 60.0;
		if (perMinute <= 0)
		{
			return false;
		}
		// Objects.hash is multiplicative (linear in the minute — rolls drifted
		// by 0.0005/slot and never crossed the threshold); splitmix mixes.
		final double roll = (splitmix(partyKey * 60L + minute) & 0xFFFFFFFFL) / (double) (1L << 32);
		return roll < perMinute;
	}

	private static long splitmix(long seed)
	{
		seed += 0x9E3779B97F4A7C15L;
		seed = (seed ^ (seed >>> 30)) * 0xBF58476D1CE4E5B9L;
		seed = (seed ^ (seed >>> 27)) * 0x94D049BB133111EBL;
		return seed ^ (seed >>> 31);
	}

	/** A party finishing a patrol waits {@code pkHuntCooldownMin}. */
	public static boolean cooldownOk(long partyKey, long nowMs, Map<Long, Long> lastPatrolEnd, long cooldownMs)
	{
		final Long last = lastPatrolEnd.get(partyKey);
		return (last == null) || (nowMs - last >= cooldownMs);
	}

	/**
	 * Nearest anchor of the hunter's tier that carries foreign presence
	 * (§9.6: priority to anchors the registry sees occupied).
	 */
	public static AnchorOpt pickAnchor(List<AnchorOpt> anchors, Map<String, Integer> occupancy, int level, int fromX, int fromY)
	{
		AnchorOpt best = null;
		long bestDist = Long.MAX_VALUE;
		for (AnchorOpt a : anchors)
		{
			if ((level < a.minLevel()) || (level > a.maxLevel()))
			{
				continue;
			}
			if (occupancy.getOrDefault(a.name(), 0) < 1)
			{
				continue; // hunt where the strangers are
			}
			final long dx = a.x() - fromX;
			final long dy = a.y() - fromY;
			final long d = (long) Math.sqrt((dx * dx) + (dy * dy));
			if (d < bestDist)
			{
				bestDist = d;
				best = a;
			}
		}
		return best;
	}

	/**
	 * Victim gates (§9.6/§10.4): at least 20, within the tier window of the
	 * hunter, not inside a peaceful zone.
	 */
	public static boolean victimOk(int victimLevel, int victimPartySize, int hunterLevel, boolean peacefulZone)
	{
		if (peacefulZone)
		{
			return false;
		}
		if (victimLevel < 20)
		{
			return false;
		}
		// not 2+ tiers younger: a tier spans ~20 levels in the lower band
		return Math.abs(hunterLevel - victimLevel) <= 20;
	}
}
