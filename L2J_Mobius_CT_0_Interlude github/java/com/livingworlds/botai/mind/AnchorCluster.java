package com.livingworlds.botai.mind;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * M43 (2026-12-22, slice #7): an anchor's cluster — every anchor within the
 * radius (the cruma towers sit ~1.5-2k apart and behave as ONE region).
 * Anti-camp counts deaths per cluster identity, and migration/eviction exclude
 * the whole cluster: before this, a victim died 15 times in the belt without
 * one anchor ever reaching the 3-in-30min threshold, and eviction from a
 * benched tower re-picked the next tower over, 1547 units away.
 */
public final class AnchorCluster
{
	private AnchorCluster()
	{
	}

	/** All anchor names within {@code radius} of {@code home} (itself
	 * included). The cluster's stable identity is the set's smallest member
	 * (min over the returned set) — same from every member. */
	public static Set<String> around(List<Anchor> anchors, Anchor home, int radius)
	{
		final Set<String> out = new HashSet<>();
		for (Anchor a : anchors)
		{
			final long dx = a.x() - home.x();
			final long dy = a.y() - home.y();
			if ((dx * dx) + (dy * dy) <= ((long) radius * radius))
			{
				out.add(a.name());
			}
		}
		return out;
	}
}
