package com.livingworlds.botai.layers;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §12.4/§13 engage jitter (Wi 1.5): a per-bot delay before the first attack
 * after engaging — reads as human and desynchronizes the tick load. Seeded by
 * botId alone (stable per bot), bounded by the config window.
 */
public final class EngageJitter
{
	private EngageJitter()
	{
	}

	public static int ms(long botId)
	{
		final int span = Math.max(0, BotAiConfig.ENGAGE_JITTER_MAX_MS - BotAiConfig.ENGAGE_JITTER_MIN_MS);
		final long mix = (botId * 0x9E3779B97F4A7C15L) >>> 16;
		return BotAiConfig.ENGAGE_JITTER_MIN_MS + (int) (mix % (span + 1));
	}
}
