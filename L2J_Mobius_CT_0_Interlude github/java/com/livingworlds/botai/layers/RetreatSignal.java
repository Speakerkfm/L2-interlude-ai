package com.livingworlds.botai.layers;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §12.3 retreat signal (Wi 1.5): one boolean from three independent sources —
 * party HP below the threshold, the leader dead, or the enemy's numeric
 * advantage strictly beyond {@code RETREAT_ENEMY_ADVANTAGE}. Any single source
 * is enough; thresholds live in BotAiConfig.
 */
public final class RetreatSignal
{
	private RetreatSignal()
	{
	}

	public static boolean shouldRetreat(int partyHpAvgPct, boolean leaderAlive, int partyAlive, int enemyCount)
	{
		if (partyHpAvgPct < BotAiConfig.RETREAT_HP_PCT)
		{
			return true;
		}
		if (!leaderAlive)
		{
			return true;
		}
		final int alive = Math.max(0, partyAlive);
		return enemyCount > (alive * BotAiConfig.RETREAT_ENEMY_ADVANTAGE);
	}
}
