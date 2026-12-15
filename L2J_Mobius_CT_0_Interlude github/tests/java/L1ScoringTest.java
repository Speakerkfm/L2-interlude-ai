/*
 * Wi [PHASE-1.3] l1-scoring acceptance harness (ATDD, spec docs/specs/phase-1/l1-scoring.md AC2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Game-free: the §4.3 utility function over plain TargetFacts; the
 * knownlist/legality mapping is stand-side (BotAiBootstrap adapter).
 *
 * Checks:
 *  - every weight flips the winner against a neutral baseline;
 *  - threatOf is monotonic in level / gearTier / classWeight;
 *  - illegal (NONE) and under MIN_PVP_LEVEL candidates are filtered before
 *    scoring, whatever their other advantages; beyond radius likewise;
 *  - empty stream -> empty; deterministic tie-break (lower targetId);
 *  - weights come from BotAiConfig (override flips the winner);
 *  - malformed facts (negative/NaN) never throw.
 */
public class L1ScoringTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	static com.livingworlds.botai.layers.TargetFacts.Builder facts(long id)
	{
		return com.livingworlds.botai.layers.TargetFacts.builder().targetId(id).level(40).gearTier(2).classWeight(0.5).distance(500).hpPct(80).hostility(com.livingworlds.botai.layers.HostilityReason.FLAGGED_PK);
	}

	static com.livingworlds.botai.layers.L1TargetScoring.Weights w(double threat, double focus, double dist, double lowhp, double grudge, double call)
	{
		return new com.livingworlds.botai.layers.L1TargetScoring.Weights(threat, focus, dist, lowhp, grudge, call);
	}

	static java.util.Optional<com.livingworlds.botai.layers.TargetFacts> pick(java.util.stream.Stream<com.livingworlds.botai.layers.TargetFacts> s, com.livingworlds.botai.layers.L1TargetScoring.Weights w)
	{
		return com.livingworlds.botai.layers.L1TargetScoring.pickBest(s, w, com.livingworlds.botai.config.BotAiConfig.MIN_PVP_LEVEL, com.livingworlds.botai.config.BotAiConfig.ATTENTION_RADIUS);
	}

	public static void main(String[] args)
	{
		final int R = com.livingworlds.botai.config.BotAiConfig.ATTENTION_RADIUS;
		final int minLvl = com.livingworlds.botai.config.BotAiConfig.MIN_PVP_LEVEL;

		// --- every weight flips the winner -----------------------------------
		check("dist-closer-wins", pick(java.util.stream.Stream.of(facts(1).distance(R / 4).build(), facts(2).distance(R * 3 / 4).build()), w(0, 0, 1, 0, 0, 0)).orElseThrow().targetId() == 1, "closer must win");
		check("lowhp-lower-wins", pick(java.util.stream.Stream.of(facts(1).hpPct(20).build(), facts(2).hpPct(90).build()), w(0, 0, 0, 1, 0, 0)).orElseThrow().targetId() == 1, "lower HP must win");
		check("focus-wins", pick(java.util.stream.Stream.of(facts(1).focus(true).build(), facts(2).focus(false).build()), w(0, 1, 0, 0, 0, 0)).orElseThrow().targetId() == 1, "focus must win");
		check("grudge-wins", pick(java.util.stream.Stream.of(facts(1).grudge(true).build(), facts(2).grudge(false).build()), w(0, 0, 0, 0, 1, 0)).orElseThrow().targetId() == 1, "grudge must win");
		check("call-wins", pick(java.util.stream.Stream.of(facts(1).called(true).build(), facts(2).called(false).build()), w(0, 0, 0, 0, 0, 1)).orElseThrow().targetId() == 1, "leader call must win");

		// --- threat monotonicity ----------------------------------------------
		check("threat-level", pick(java.util.stream.Stream.of(facts(1).level(30).build(), facts(2).level(60).build()), w(1, 0, 0, 0, 0, 0)).orElseThrow().targetId() == 2, "higher level must win");
		check("threat-gear", pick(java.util.stream.Stream.of(facts(1).gearTier(1).build(), facts(2).gearTier(4).build()), w(1, 0, 0, 0, 0, 0)).orElseThrow().targetId() == 2, "higher gear must win");
		check("threat-class", pick(java.util.stream.Stream.of(facts(1).classWeight(0.1).build(), facts(2).classWeight(0.9).build()), w(1, 0, 0, 0, 0, 0)).orElseThrow().targetId() == 2, "heavier class must win");

		// --- filters precede scoring -------------------------------------------
		check("illegal-filtered", pick(java.util.stream.Stream.of(facts(1).hostility(com.livingworlds.botai.layers.HostilityReason.NONE).level(70).hpPct(10).distance(50).focus(true).build(), facts(2).build()), w(1, 1, 1, 1, 1, 1)).orElseThrow().targetId() == 2, "NONE hostility never scored");
		check("level-filtered", pick(java.util.stream.Stream.of(facts(1).level(minLvl - 1).build(), facts(2).level(minLvl).build()), w(1, 1, 1, 1, 1, 1)).orElseThrow().targetId() == 2, "under MIN_PVP_LEVEL filtered");
		check("radius-filtered", pick(java.util.stream.Stream.of(facts(1).distance(R + 1).build(), facts(2).build()), w(1, 1, 1, 1, 1, 1)).orElseThrow().targetId() == 2, "beyond radius filtered");

		// --- degenerate inputs ---------------------------------------------------
		check("empty-stream", pick(java.util.stream.Stream.empty(), w(1, 1, 1, 1, 1, 1)).isEmpty(), "empty in, empty out");
		check("tie-break", pick(java.util.stream.Stream.of(facts(7).build(), facts(3).build()), w(0, 0, 0, 0, 0, 0)).orElseThrow().targetId() == 3, "equal facts -> lower id");
		try
		{
			pick(java.util.stream.Stream.of(facts(1).hpPct(-20).gearTier(-1).classWeight(-0.5).distance(-99).level(-5).build(), facts(2).hostility(com.livingworlds.botai.layers.HostilityReason.NONE).build()), w(1, 1, 1, 1, 1, 1));
			check("malformed-ok", true, "");
		}
		catch (Throwable e)
		{
			check("malformed-ok", false, "threw: " + e);
		}
		try
		{
			com.livingworlds.botai.layers.L1TargetScoring.score(null, null, R);
			check("null-score-ok", true, "");
		}
		catch (Throwable e)
		{
			check("null-score-ok", false, "threw: " + e);
		}

		// --- config coupling ------------------------------------------------------
		final double savedFocus = com.livingworlds.botai.config.BotAiConfig.W_FOCUS;
		try
		{
			// Far + focused vs near + unfocused: with default w_focus the far
			// focused one loses only if w_focus small; raising it must flip.
			final var farFocused = facts(1).distance(R).focus(true).build();
			final var nearPlain = facts(2).distance(1).build();
			com.livingworlds.botai.config.BotAiConfig.W_FOCUS = 0;
			final boolean plainWins = pick(java.util.stream.Stream.of(farFocused, nearPlain), com.livingworlds.botai.layers.L1TargetScoring.Weights.fromConfig()).orElseThrow().targetId() == 2;
			com.livingworlds.botai.config.BotAiConfig.W_FOCUS = 100;
			final boolean focusedWins = pick(java.util.stream.Stream.of(farFocused, nearPlain), com.livingworlds.botai.layers.L1TargetScoring.Weights.fromConfig()).orElseThrow().targetId() == 1;
			check("config-override", plainWins && focusedWins, "w_focus override must flip the winner (plain=" + plainWins + " focused=" + focusedWins + ")");
		}
		finally
		{
			com.livingworlds.botai.config.BotAiConfig.W_FOCUS = savedFocus;
		}

		System.out.println(_failures == 0 ? "L1ScoringTest OK (0 failures)" : "L1ScoringTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
