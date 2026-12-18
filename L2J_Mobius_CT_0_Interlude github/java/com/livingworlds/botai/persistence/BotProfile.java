package com.livingworlds.botai.persistence;

/**
 * Personality profile of one bot (Wi 2.1, Appendix B bot_profile). Traits are
 * 0..1 floats; meaning attached to each lives in the layers that consume them
 * (Wi 2.2). Plain data on purpose.
 */
public record BotProfile(int botId, String botName, float aggression, float loyalty, float greed, float discipline, float riskTolerance, float chattiness, float ambition, boolean isLeader)
{
	/** Clamp helper for seeded/upserted values: the column domain is 0..1. */
	public BotProfile
	{
		aggression = clamp(aggression);
		loyalty = clamp(loyalty);
		greed = clamp(greed);
		discipline = clamp(discipline);
		riskTolerance = clamp(riskTolerance);
		chattiness = clamp(chattiness);
		ambition = clamp(ambition);
	}

	private static float clamp(float v)
	{
		return (v < 0f) ? 0f : (v > 1f) ? 1f : v;
	}
}
