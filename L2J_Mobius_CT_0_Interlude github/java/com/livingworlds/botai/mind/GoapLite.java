package com.livingworlds.botai.mind;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * GOAP-lite selection (§4.4, Wi 2.6): ready plan templates win by utility —
 * needs (gear/adena/inventory/grudge) beat the FARM_SPOT baseline; distance
 * only ever penalizes, never invents a need. Raid/epic windows arrive in
 * Phase 4; their thresholds stay configured.
 */
public final class GoapLite
{
	private GoapLite()
	{
	}

	public static Goal pickGoal(GoalFacts f)
	{
		if (f == null)
		{
			return Goal.FARM_SPOT;
		}
		// §4.4 AMBUSH mirrors the Wi 2.5 roll conditions as a goal
		if ((f.partyAggression() >= BotAiConfig.AMBUSH_AGGRESSION_THRESHOLD) && (f.legalTargetNear() >= 1.0) && (f.hpPct() >= 50))
		{
			return Goal.AMBUSH;
		}
		// AVENGE: an open grudge the clan has formalized
		if ((f.grudgeSeverity() >= BotAiConfig.AVENGE_GRUDGE_MIN) && (f.revengeDeclared() == 1))
		{
			return Goal.AVENGE;
		}
		// TRADE: inventory pressure
		if (f.inventoryPct() >= BotAiConfig.TRADE_INVENTORY_PCT)
		{
			return Goal.TRADE;
		}
		// GEAR_UP: gear below the level norm (or a deep adena deficit)
		if ((f.gearScore() <= BotAiConfig.GEAR_UP_SCORE) || (f.adenaDeficitPct() >= BotAiConfig.GEAR_UP_ADENA_DEFICIT_PCT))
		{
			return Goal.GEAR_UP;
		}
		return Goal.FARM_SPOT;
	}

	/** Re-evaluation cadence for a bot's current goal. */
	public static boolean reevalDue(long lastChangeMs, long nowMs)
	{
		return (nowMs - lastChangeMs) >= (BotAiConfig.GOAL_REEVAL_SEC * 1000L);
	}
}
