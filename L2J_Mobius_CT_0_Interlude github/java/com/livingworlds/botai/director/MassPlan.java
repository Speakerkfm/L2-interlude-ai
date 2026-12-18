package com.livingworlds.botai.director;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 4.5 (§12.5, §9.8 A5): game-free mass battle planning. The call gates,
 * the front (rally) choice, the start condition and the outcome rules.
 * Deterministic — the officer script is code, not LLM (§7.6).
 */
public final class MassPlan
{
	private MassPlan()
	{
	}

	/**
	 * Officer's call gates: an ACTIVE war, both sides above the party
	 * minimum, and the clan pair outside its battle cooldown.
	 *
	 * @param lastBattleByPair pairKey (min,max of the two clan ids) → battle end ms
	 */
	public static boolean shouldCall(boolean warActive, int attackerParties, int defenderParties, long nowMs, Map<Long, Long> lastBattleByPair, long clanA, long clanB)
	{
		if (!warActive)
		{
			return false;
		}
		if ((attackerParties < BotAiConfig.MASS_BATTLE_MIN_PARTIES) || (defenderParties < BotAiConfig.MASS_BATTLE_MIN_PARTIES))
		{
			return false;
		}
		final long pair = pairKey(clanA, clanB);
		final Long last = lastBattleByPair.get(pair);
		return (last == null) || (nowMs - last >= BotAiConfig.MASS_BATTLE_COOLDOWN_MIN * 60_000L);
	}

	public static long pairKey(long clanA, long clanB)
	{
		return (Math.min(clanA, clanB) << 32) | (Math.max(clanA, clanB) & 0xFFFFFFFFL);
	}

	/**
	 * The front: the anchor where the two clans' presence intersects the
	 * most ({@code presence} → {attackerParties, defenderParties}).
	 */
	public static String pickRally(Map<String, int[]> presence, Set<String> anchors)
	{
		String best = null;
		int bestSum = -1;
		for (String a : anchors)
		{
			final int[] sides = presence.get(a);
			if ((sides == null) || (sides.length < 2))
			{
				continue;
			}
			final int sum = Math.min(sides[0], sides[1]) * 10 + sides[0] + sides[1];
			if (sum > bestSum)
			{
				bestSum = sum;
				best = a;
			}
		}
		return best;
	}

	/**
	 * Start condition: both sides have their minimum assembled inside
	 * {@code battleStartRadius} (distances of assembled parties).
	 */
	public static boolean battleStart(int attackerAssembled, int defenderAssembled, List<Integer> attackerDistances, List<Integer> defenderDistances)
	{
		if ((attackerAssembled < BotAiConfig.MASS_BATTLE_MIN_PARTIES) || (defenderAssembled < BotAiConfig.MASS_BATTLE_MIN_PARTIES))
		{
			return false;
		}
		return inside(attackerDistances) && inside(defenderDistances);
	}

	private static boolean inside(List<Integer> distances)
	{
		for (int d : distances)
		{
			if (d > BotAiConfig.BATTLE_START_RADIUS)
			{
				return false;
			}
		}
		return true;
	}

	/** KPI §14.1: the assembly must complete within 15 minutes. */
	public static boolean assemblyTimeOk(long callMs, long assembledMs)
	{
		return (assembledMs - callMs) <= 15 * 60_000L;
	}

	/** Outcome: fewer losses wins; a tie has no winner (0). */
	public static int winner(int attackerLosses, int defenderLosses)
	{
		if (attackerLosses < defenderLosses)
		{
			return 1;
		}
		if (defenderLosses < attackerLosses)
		{
			return 2;
		}
		return 0;
	}
}
