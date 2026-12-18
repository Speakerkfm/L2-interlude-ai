package com.livingworlds.botai.mind;

import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.persistence.BotProfile;

/**
 * Trait → threshold tuning (Wi 2.2, §6.1). Traits SHIFT thresholds; they never
 * invent new FSM states — class habits stay L0 rules. All formulas are pure
 * functions of the profile so tests pin exact boundaries. A null profile (no
 * persistence) falls back to the BotAiConfig globals: bots without profiles
 * behave exactly like Phase 1.
 */
public final class TraitTuning
{
	private TraitTuning()
	{
	}

	private static float lerp(float lo, float hi, float v)
	{
		return lo + ((hi - lo) * v);
	}

	/** Aggression: braver bots retreat later. 0.15 .. 0.55. */
	public static float retreatHpPct(BotProfile p)
	{
		return p == null ? BotAiConfig.RETREAT_HP_PCT : lerp(0.15f, 0.55f, p.aggression());
	}

	/** Risk tolerance: how long a lost target is worth chasing. 6 .. 16 s. */
	public static int pursuitMaxSec(BotProfile p)
	{
		return p == null ? BotAiConfig.PURSUIT_MAX_SEC : Math.round(lerp(6f, 16f, p.riskTolerance()));
	}

	/** Discipline: probability an order from the leader is followed. 0.5 .. 1.0. */
	public static double orderProbability(BotProfile p)
	{
		return p == null ? BotAiConfig.DISCIPLINE_DEFAULT : lerp(0.5f, 1.0f, p.discipline());
	}

	/** Loyalty: reaction delay to the leader's order. 1200 .. 200 ms. */
	public static long orderDelayMs(BotProfile p)
	{
		return p == null ? 0L : Math.round(lerp(1200f, 200f, p.loyalty()));
	}

	/** Greed: loot pickup radius. 400 .. 1200. */
	public static int lootRadius(BotProfile p)
	{
		return p == null ? BotAiConfig.LOOT_RADIUS : Math.round(lerp(400f, 1200f, p.greed()));
	}

	/** Chattiness: canned chat threshold — Wi 2.5 reads it, 0 keeps chat silent. */
	public static float chatThreshold(BotProfile p)
	{
		return p == null ? 1.01f : lerp(0.2f, 0.95f, p.chattiness());
	}
}
