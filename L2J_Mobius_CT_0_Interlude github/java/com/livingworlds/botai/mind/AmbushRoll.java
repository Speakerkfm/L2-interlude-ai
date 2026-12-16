package com.livingworlds.botai.mind;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §9.7 spontaneous skirmish roll (Wi 2.5). One deterministic try per
 * (partyKey, window): modifiers push the party's mean aggression toward or
 * past the stock threshold; the roll itself is a hash-seeded coin so tests
 * pin rates without sleeping. Tier proximity and the level floor are hard
 * gates before any roll.
 */
public final class AmbushRoll
{
	private AmbushRoll()
	{
	}

	/**
	 * @param aggression   attacking party's mean aggression (0..1)
	 * @param advantage    attacker members minus defender members
	 * @param riskTolerance attacking party's mean risk tolerance (0..1)
	 * @param freshGrudge  open grudge severity against the defenders' clan
	 * @param attackerLevel attacking party's mean level
	 * @param defenderLevel defending party's mean level
	 * @param tierGap     |attacker tier - defender tier|
	 * @param window      the roll window (deterministic seed component)
	 */
	public static boolean triggers(double aggression, int advantage, double riskTolerance, int freshGrudge, int attackerLevel, int defenderLevel, int tierGap, long window)
	{
		if (attackerLevel < BotAiConfig.PARTY_MIN_LEVEL)
		{
			return false;
		}
		if (tierGap > BotAiConfig.BAND_PROXIMITY_AMBUSH)
		{
			return false;
		}
		// Effective aggression: numbers advantage and daring push up; a fresh
		// grudge against the defenders pushes hardest (revenge "here and now").
		double effective = aggression;
		effective += advantage * 0.06;
		effective += (riskTolerance - 0.5) * 0.10;
		effective += freshGrudge * 0.08;
		if (effective < BotAiConfig.AMBUSH_AGGRESSION_THRESHOLD)
		{
			return false;
		}
		// The coin: deterministic per window; the further past the threshold,
		// the likelier. 0.70 stock: aggression 1.0 + modifiers saturates to 1.
		final double headroom = Math.min(1.0, (effective - BotAiConfig.AMBUSH_AGGRESSION_THRESHOLD) / Math.max(0.01, 1.0 - BotAiConfig.AMBUSH_AGGRESSION_THRESHOLD));
		final double coin = coin(window, attackerLevel * 31 + defenderLevel);
		return coin < (0.15 + (0.85 * headroom));
	}

	/** True while the cooldown window holds after a triggered ambush. */
	public static boolean cooldownActive(long triggeredAtWindow, long nowWindow)
	{
		return (nowWindow - triggeredAtWindow) <= BotAiConfig.AMBUSH_COOLDOWN_MIN;
	}

	private static double coin(long window, long salt)
	{
		long h = (window * 0x9E3779B97F4A7C15L) ^ (salt * 0xBF58476D1CE4E5B9L);
		h ^= (h >>> 30);
		h *= 0x94D049BB133111EBL;
		h ^= (h >>> 31);
		return (h >>> 11) / (double) (1L << 53);
	}
}
