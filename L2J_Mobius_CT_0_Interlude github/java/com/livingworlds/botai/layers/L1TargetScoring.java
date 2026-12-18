package com.livingworlds.botai.layers;

import java.util.Comparator;
import java.util.Optional;
import java.util.stream.Stream;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * L1 utility scoring of targets (Wi 1.3, TDD §4.3):
 *
 * <pre>
 * score = w_threat * threatOf(t)          // level + gear + class weight
 *       + w_focus  * isFocus(t)           // party focus target
 *       + w_dist   * (1 - dist/R)         // closer is better
 *       + w_lowhp  * (1 - hpPct)          // finishing blows
 *       + w_grudge * grudge(t)
 *       + w_call   * calledByLeader(t)
 * </pre>
 *
 * Legality ({@link HostilityReason} = NONE) and the MIN_PVP_LEVEL floor are
 * filters that precede scoring: an illegal candidate is never scored however
 * attractive. Personality traits (§6.1) modulate the weights later — the
 * {@link Weights} record is the hook.
 */
public final class L1TargetScoring
{
	/** The six §4.3 weights; {@link #fromConfig()} reads the Appendix-E defaults. */
	public record Weights(double threat, double focus, double dist, double lowhp, double grudge, double call)
	{
	}

	private L1TargetScoring()
	{
	}

	public static Weights fromConfig()
	{
		return new Weights(BotAiConfig.W_THREAT, BotAiConfig.W_FOCUS, BotAiConfig.W_DIST, BotAiConfig.W_LOWHP, BotAiConfig.W_GRUDGE, BotAiConfig.W_CALL);
	}

	/** threatOf: linear blend, documented in §4.3 as "level + gear + class weight". */
	static double threatOf(TargetFacts t)
	{
		return (0.5 * t.level()) + (0.3 * t.gearTier()) + (0.2 * t.classWeight());
	}

	/** The §4.3 formula for one candidate; null-safe (0 for null input). */
	public static double score(TargetFacts t, Weights w, int radius)
	{
		if ((t == null) || (w == null))
		{
			return 0;
		}
		final double r = (radius > 0) ? radius : 1;
		final double distTerm = Math.max(0.0, 1.0 - (clampMin(t.distance(), 0) / r));
		final double hpTerm = 1.0 - (clampPct(t.hpPct()) / 100.0);
		return (w.threat() * threatOf(t)) + (w.focus() * (t.focus() ? 1 : 0)) + (w.dist() * distTerm) + (w.lowhp() * hpTerm) + (w.grudge() * (t.grudge() ? 1 : 0)) + (w.call() * (t.called() ? 1 : 0));
	}

	/**
	 * Best legal target, or empty. Filters first (hostility, MIN_PVP_LEVEL,
	 * radius), then maximum score; ties break to the lower targetId so the
	 * choice is deterministic across shards and runs.
	 */
	public static Optional<TargetFacts> pickBest(Stream<TargetFacts> candidates, Weights w, int minPvpLevel, int radius)
	{
		if ((candidates == null) || (w == null))
		{
			return Optional.empty();
		}
		return candidates.filter(t -> (t != null) && (t.hostility() != HostilityReason.NONE) && (t.level() >= minPvpLevel) && (t.distance() <= radius)).max(Comparator.comparingDouble((TargetFacts t) -> score(t, w, radius)).thenComparing(Comparator.comparingLong(TargetFacts::targetId).reversed()));
	}

	private static double clampMin(double v, double min)
	{
		return Double.isNaN(v) ? min : Math.max(min, v);
	}

	private static double clampPct(double v)
	{
		if (Double.isNaN(v))
		{
			return 100;
		}
		return Math.max(0, Math.min(100, v));
	}
}
