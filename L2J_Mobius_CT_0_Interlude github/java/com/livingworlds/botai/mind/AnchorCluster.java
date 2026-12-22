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

	/** The anchor's region tag: the name without its trailing tower/nest
	 * number — "cruma-tower-8" -> "cruma-tower". The cruma chain outspans
	 * any sane radius, so leaving an anchor must exclude the whole named
	 * region, not just the radius cluster (M44: evictions herded 1:1 back
	 * into the belt, tower-8 -> tower-2, 92% of world kills stayed cruma). */
	public static String regionOf(String name)
	{
		final int cut = name.lastIndexOf('-');
		return (cut > 0) && isTailNumber(name, cut + 1) ? name.substring(0, cut) : name;
	}

	/** The exclusion set for LEAVING {@code home}: its radius cluster plus
	 * every anchor of the same region. Deaths still accumulate per radius
	 * cluster (M43); only the exit path widens to the region. */
	public static Set<String> leaving(List<Anchor> anchors, Anchor home, int radius)
	{
		final Set<String> out = around(anchors, home, radius);
		final String region = regionOf(home.name());
		for (Anchor a : anchors)
		{
			if (regionOf(a.name()).equals(region))
			{
				out.add(a.name());
			}
		}
		return out;
	}

	private static boolean isTailNumber(String s, int from)
	{
		for (int i = from; i < s.length(); i++)
		{
			if (!Character.isDigit(s.charAt(i)))
			{
				return false;
			}
		}
		return s.length() > from;
	}
}
