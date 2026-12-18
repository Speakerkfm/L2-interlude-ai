package com.livingworlds.botai.layers;

import java.util.Random;

/**
 * Probabilistic order-following (Wi 1.4, §12.2): a member follows the
 * leader's focus call with probability {@code p} — imperfection is allowed
 * and wanted (perfect obedience reads as botting). The roll is seeded by
 * (botId, bucket) so the same world state decides the same way; the bucket is
 * the caller's tick counter, giving a fresh roll per L1 cycle. Personality
 * traits (§6.1) modulate p in Phase 2; until then the config default is used.
 */
public final class Discipline
{
	private Discipline()
	{
	}

	/** One roll: does this bot follow the call this bucket? */
	public static boolean follows(long botId, long bucket, double p)
	{
		if (p >= 1.0)
		{
			return true;
		}
		if (p <= 0.0)
		{
			return false;
		}
		// 48-bit seed: bot + bucket mix (splitmix-style, cheap and stable)
		final long seed = (botId * 0x9E3779B97F4A7C15L) ^ (bucket * 0xBF58476D1CE4E5B9L);
		return new Random(seed).nextDouble() < p;
	}
}
