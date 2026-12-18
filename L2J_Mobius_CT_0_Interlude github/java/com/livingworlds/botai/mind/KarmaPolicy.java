package com.livingworlds.botai.mind;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §8.6 karma awareness (Wi 2.4): a red bot is not immunized — it farms
 * passively and avoids towns/guards until the engine decays its karma.
 * Self-defense stays legal at any karma: being attacked overrides passivity
 * (the §4.3 table already makes reds legal targets for everyone).
 */
public final class KarmaPolicy
{
	public enum Verdict
	{
		NORMAL,
		FARM_PASSIVE,
		AVOID_CIVILIZATION
	}

	private KarmaPolicy()
	{
	}

	public static Verdict decide(int karma, boolean nearTown, boolean guardNearby)
	{
		return decide(karma, nearTown, guardNearby, false);
	}

	/** @param underAttack the bot is currently taking damage */
	public static Verdict decide(int karma, boolean nearTown, boolean guardNearby, boolean underAttack)
	{
		if (karma < BotAiConfig.PK_KARMA_THRESHOLD)
		{
			return Verdict.NORMAL;
		}
		if (underAttack)
		{
			return Verdict.NORMAL; // self-defense, §8.6: no bot immunity either way
		}
		return (nearTown || guardNearby) ? Verdict.AVOID_CIVILIZATION : Verdict.FARM_PASSIVE;
	}
}
