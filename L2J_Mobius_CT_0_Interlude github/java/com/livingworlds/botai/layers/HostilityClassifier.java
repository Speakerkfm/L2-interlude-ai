package com.livingworlds.botai.layers;

/**
 * Static facade over {@link HostilityVerdict#classify} kept for the harness
 * shape (Wi 2.3): classify(clanWar, grudgeSum, contest, pvpFlag, ambush).
 */
public final class HostilityClassifier
{
	private HostilityClassifier()
	{
	}

	public static HostilityVerdict classify(boolean clanWar, int grudgeSum, boolean contest, int pvpFlag, boolean ambush, int karma)
	{
		return HostilityVerdict.classify(clanWar, grudgeSum, contest, pvpFlag, ambush, karma);
	}
}
