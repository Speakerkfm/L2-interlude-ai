package com.livingworlds.botai.director;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wi 5.6: A*-lite routing over the anchor graph built from spatial
 * neighbourhood; long travels walk proven edges, unreachable components
 * fall back to a GK jump. Game-free decision core.
 */
public final class GeoRouter
{
	private final List<GeoLearned.Anchor> _anchors;
	private final GeoLearned _learned;
	private final int _neighbourDist;
	private final int _routeMinDist;

	public GeoRouter(List<GeoLearned.Anchor> anchors, GeoLearned learned, int neighbourDist, int routeMinDist)
	{
		_anchors = anchors;
		_learned = learned;
		_neighbourDist = neighbourDist;
		_routeMinDist = routeMinDist;
	}

	/**
	 * Route from anchor {@code from} to {@code to}: the anchor names of the
	 * walk in order, a direct pair for short hops, or null/empty when no
	 * proven-edge path exists (the caller GK-jumps).
	 */
	public List<String> route(String from, String to)
	{
		final GeoLearned.Anchor a = find(from);
		final GeoLearned.Anchor b = find(to);
		if ((a == null) || (b == null) || from.equals(to))
		{
			return List.of();
		}
		if ((dist(a, b) <= _routeMinDist) && !_learned.edgeBlocked(from, to, 3))
		{
			return List.of(from, to);
		}
		// M8: a short hop over a dead edge falls through to the BFS detour
		// (or the empty GK fallback) instead of walking bots into a wall.
		// BFS over the neighbour graph, skipping blocked edges
		final Map<String, String> prev = new HashMap<>();
		final ArrayDeque<String> queue = new ArrayDeque<>();
		queue.add(from);
		prev.put(from, from);
		while (!queue.isEmpty())
		{
			final String cur = queue.poll();
			final GeoLearned.Anchor ca = find(cur);
			for (GeoLearned.Anchor n : _anchors)
			{
				final String name = n.name;
				if (prev.containsKey(name) || ((ca != null) && (dist(ca, n) > _neighbourDist)))
				{
					continue;
				}
				if (_learned.edgeBlocked(cur, name, 3))
				{
					continue;
				}
				prev.put(name, cur);
				if (name.equals(to))
				{
					final List<String> path = new ArrayList<>();
					String step = to;
					while (!step.equals(from))
					{
						path.add(0, step);
						step = prev.get(step);
					}
					path.add(0, from);
					return path;
				}
				queue.add(name);
			}
		}
		return List.of();
	}

	private GeoLearned.Anchor find(String name)
	{
		for (GeoLearned.Anchor a : _anchors)
		{
			if (a.name.equals(name))
			{
				return a;
			}
		}
		return null;
	}

	private static long dist(GeoLearned.Anchor a, GeoLearned.Anchor b)
	{
		final long dx = a.x - b.x;
		final long dy = a.y - b.y;
		return (long) Math.sqrt(dx * dx + dy * dy);
	}
}
