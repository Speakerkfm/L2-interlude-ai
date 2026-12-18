package com.livingworlds.botai.social;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 4.1 (§9.1): fight-or-withdraw utility for spot contests. Deterministic,
 * no LLM (§8.6 — field contests are L2 competence).
 */
public final class ContestUtility
{
	public enum Decision
	{
		FIGHT,
		WITHDRAW
	}

	private ContestUtility()
	{
	}

	/**
	 * @param strengthRatio our party power vs theirs (levels+sizing, >1 = we are stronger)
	 * @param aggression    attacker party average trait [0..1]
	 * @param discipline    attacker party average trait [0..1]
	 * @param grudgeHeat    open grudges vs the target party/clan (severity sum)
	 */
	public static Decision decide(double strengthRatio, double aggression, double discipline, int grudgeHeat)
	{
		final double temper = 0.5 + aggression / 2.0; // [0.5..1]
		final double cohesion = 0.75 + discipline / 4.0; // [0.75..1]
		final double hate = Math.min(0.35, grudgeHeat * 0.05); // revenge pushes, capped
		final double score = strengthRatio * temper * cohesion + hate;
		if (strengthRatio < 0.15)
		{
			return Decision.WITHDRAW; // never-suicidal floor
		}
		return score >= BotAiConfig.SPOT_CONTEST_UTILITY_BASE ? Decision.FIGHT : Decision.WITHDRAW;
	}
}
