package com.livingworlds.botai.economy;

/**
 * Pure war-economy math (TDD §11). Game-free: the stand wiring moves adena via
 * WarChestDao and the player inventory; every formula lives here.
 */
public final class EconomyFlow
{
	private EconomyFlow()
	{
	}

	/**
	 * Share of farmed adena a bot contributes to its clan chest: greed scales
	 * linearly between the configured min and max share (§11 circulation).
	 */
	public static long farmShare(long adena, double greed, double minShare, double maxShare)
	{
		final double g = Math.max(0.0, Math.min(1.0, greed));
		final double share = minShare + (maxShare - minShare) * g;
		return Math.round(adena * share);
	}

	/**
	 * Compensation to a fallen member: the base cost at the mid reference
	 * level 40, plus a surcharge per level above it (expensive gear time).
	 */
	public static long compensation(int level, long baseCost)
	{
		return baseCost + (Math.max(0, level - 40) * 500L);
	}

	/** Adena in circulation: member wallets plus clan chests (§10.1 m0). */
	public static long m0(long[] botAdena, long[] clanChests)
	{
		long sum = 0;
		for (long v : botAdena)
		{
			sum += v;
		}
		for (long v : clanChests)
		{
			sum += v;
		}
		return sum;
	}

	/** A chest may only pay compensations above its war reserve (§7.4 family). */
	public static boolean canCompensate(long chest, long reserve, long cost)
	{
		return (chest - cost) >= reserve;
	}
}
