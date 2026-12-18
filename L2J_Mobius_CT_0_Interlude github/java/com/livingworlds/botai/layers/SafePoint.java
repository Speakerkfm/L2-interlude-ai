package com.livingworlds.botai.layers;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §12.3 safe point (Wi 1.5): the regroup point on the ray away from the
 * hostile at {@code RETREAT_SAFE_DIST}. Phase-1 simplification: a straight
 * defensive ray (geodata validation happens in the adapter via
 * getValidLocation); "behind a geo obstacle / toward a peace zone" needs the
 * zone index and arrives with L2 (Phase 2) — deviation noted in the Wi spec.
 */
public record SafePoint(int x, int y, int z)
{
	public static SafePoint of(int selfX, int selfY, int selfZ, int hostileX, int hostileY, int hostileZ)
	{
		final int dx = selfX - hostileX;
		final int dy = selfY - hostileY;
		final int dist = BotAiConfig.RETREAT_SAFE_DIST;
		final long len = Math.round(Math.sqrt((dx * (long) dx) + (dy * (long) dy)));
		if (len == 0)
		{
			// coincident: no direction to run — a fixed east offset, deterministic
			return new SafePoint(selfX + dist, selfY, selfZ);
		}
		return new SafePoint(selfX + (int) ((dx * dist) / len), selfY + (int) ((dy * dist) / len), selfZ);
	}
}
