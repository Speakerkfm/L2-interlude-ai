package com.livingworlds.botai.mind;

import java.util.Comparator;
import java.util.List;
import java.util.Map;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Farm-spot choice (§9.1/§9.8, Wi 2.6): level fit is a hard gate, value
 * weight wins, occupancy penalizes by config, distance breaks toward the
 * nearer, name breaks last — deterministic.
 */
public final class SpotPicker
{
	private SpotPicker()
	{
	}

	/**
	 * @param competition anchorName -> bots currently counted there
	 * @return the best anchor for the level, or null when nothing fits
	 */
	public static Anchor pick(List<Anchor> anchors, int level, Map<String, Integer> competition, int fromX, int fromY, int fromZ)
	{
		Anchor best = null;
		double bestScore = Double.NEGATIVE_INFINITY;
		for (Anchor a : anchors)
		{
			if ((level < a.minLevel()) || (level > a.maxLevel() + 3))
			{
				continue;
			}
			final int load = competition.getOrDefault(a.name(), 0);
			double score = a.weight() - (load * BotAiConfig.SPOT_COMPETITION_WEIGHT);
			final int dist = distance(fromX, fromY, fromZ, a.x(), a.y(), a.z());
			// M26a: distance is a real cost (per 10k units) — a cross-map hop
			// must be forced by crowding/level, not win a coin flip.
			score -= (dist / 10_000.0) * BotAiConfig.SPOT_DISTANCE_WEIGHT;
			if ((best == null) || (score > bestScore) || ((score == bestScore) && tie(a, best, fromX, fromY, fromZ)))
			{
				best = a;
				bestScore = score;
			}
		}
		return best;
	}

	private static boolean tie(Anchor candidate, Anchor incumbent, int x, int y, int z)
	{
		final int dc = distance(x, y, z, candidate.x(), candidate.y(), candidate.z());
		final int di = distance(x, y, z, incumbent.x(), incumbent.y(), incumbent.z());
		return (dc < di) || ((dc == di) && (candidate.name().compareTo(incumbent.name()) < 0));
	}

	private static int distance(int x1, int y1, int z1, int x2, int y2, int z2)
	{
		final double dx = x1 - x2;
		final double dy = y1 - y2;
		return (int) Math.sqrt((dx * dx) + (dy * dy));
	}
}
