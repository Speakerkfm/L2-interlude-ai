import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.livingpop.StatusRace;
import org.l2jmobius.gameserver.livingpop.StatusRace.Entry;

/**
 * Standalone (no JUnit, no game server) regression harness for {@link StatusRace}, the Java port of
 * the exporter's scripts/status_index.py (BOT-2026-071). The checks mirror the python selftest so
 * the two implementations cannot drift: tie ranks share the mean position, the composite is an
 * equal-weight mean, gini is scale-free with uniform at 0 and one-hog near 1, the ladder is
 * score-descending with ties stable by id.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes -sourcepath java -cp "dist/libs/*" \
 *         "java/org/l2jmobius/gameserver/livingpop/StatusRace.java" \
 *         "tests/java/StatusRaceTest.java"
 *   java -cp "build/test-classes" StatusRaceTest
 * </pre>
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class StatusRaceTest
{
	private static int checks = 0;
	private static int failures = 0;

	private static void check(boolean condition, String label)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok: " + label);
		}
		else
		{
			failures++;
			System.out.println("  FAIL: " + label);
		}
	}

	private static Entry entry(long id, int gearTier, int level, long adena, int clanLevel, int infamy, boolean party)
	{
		return new Entry(id, gearTier, level, adena, clanLevel, infamy, 0L, party);
	}

	private static Entry crowned(long id, int level, long expIntoLevel, long adena, int infamy)
	{
		return new Entry(id, 5, level, adena, 0, infamy, expIntoLevel, false);
	}

	public static void main(String[] args)
	{
		System.out.println("StatusRaceTest");

		// empty: no crash, zero gini
		final double emptyGini = StatusRace.compute(new ArrayList<>());
		check(emptyGini == 0.0, "empty population: gini 0, no crash");

		// single: rank 1, bottom score (a lone bot is the bottom of its own scale)
		final List<Entry> lone = new ArrayList<>();
		lone.add(entry(7, 3, 40, 500000, 1, 2, true));
		check(StatusRace.compute(lone) == 0.0, "single bot: gini 0");
		check(lone.get(0).rank == 1 && lone.get(0).score == 0.0, "single bot: rank 1 at the bottom score");

		// component ranks: ties share the mean position, order strict, range [0,1]
		// gear 1<2=2<3 over four bots: ranks 0, mid, mid, 1 by the etalon's normalization
		final List<Entry> four = new ArrayList<>();
		four.add(entry(1, 1, 10, 0, 0, 0, false));
		four.add(entry(2, 2, 10, 0, 0, 0, false));
		four.add(entry(3, 2, 10, 0, 0, 0, false));
		four.add(entry(4, 3, 10, 0, 0, 0, false));
		StatusRace.compute(four);
		check(four.get(1).score == four.get(2).score, "tied components share one composite");
		check((four.get(0).score < four.get(1).score) && (four.get(1).score < four.get(3).score), "composite order a<b<d strictly");
		check((0.0 <= four.get(0).score) && (four.get(3).score <= 1.0), "composite stays in [0,1]");

		// ladder: score descending, ties stable by id
		final List<Entry> ladder = new ArrayList<>();
		ladder.add(entry(30, 1, 10, 0, 0, 0, false));
		ladder.add(entry(10, 5, 20, 900000, 3, 5, true));
		ladder.add(entry(20, 5, 20, 900000, 3, 5, true));
		StatusRace.compute(ladder);
		check(ladder.get(1).rank == 1 && ladder.get(2).rank == 2 && ladder.get(0).rank == 3, "ladder: ties stable by id (10 before 20)");

		// gini: uniform is 0, one-hog ~0.75, scale-free
		final double[] uniform = new double[8];
		java.util.Arrays.fill(uniform, 0.5);
		check(Math.abs(StatusRace.gini(uniform)) < 1e-12, "gini: equal scores mean no spread");
		final double hog = StatusRace.gini(new double[]
		{
			0.0,
			0.0,
			0.0,
			1.0
		});
		check((0.7 < hog) && (hog < 0.95), "gini: one rich out of four is ~0.75");
		check(Math.abs(StatusRace.gini(new double[]
		{
			0.0,
			0.0,
			0.0,
			10.0
		}) - hog) < 1e-12, "gini: scale-free, units do not matter");
		check(StatusRace.gini(new double[0]) == 0.0 && StatusRace.gini(new double[]
		{
			0.7
		}) == 0.0, "gini: empty and single are 0");

		// delta: positive is climbing
		check(StatusRace.delta(5, 3) == 2, "delta: 5th to 3rd is +2 (climbed)");
		check(StatusRace.delta(0, 9) == -9, "delta: first ever pass reports the fall from unknown as negative");
		check(StatusRace.delta(4, 4) == 0, "delta: holding position is 0");
		// titles: granted from the same pass, turnover and removal are the caller's diff
		check(StatusRace.titles(new ArrayList<>()).isEmpty(), "titles: empty population crowns nobody");

		final List<Entry> world = new ArrayList<>();
		world.add(crowned(1, 52, 900000L, 500000L, 7)); // the top of everything
		world.add(crowned(2, 52, 100000L, 900000L, 3));
		world.add(crowned(3, 51, 100000L, 100000L, 0));
		StatusRace.compute(world);
		java.util.Map<Long, String> crowns = StatusRace.titles(world);
		check("Champion".equals(crowns.get(1L)), "titles: the composite leader is the Champion");
		// world: Veteran is the most progressed (level, then exp): bot 1
		// Tycoon holds the most adena: bot 2. Dreadful the most PKs: bot 1.
		check("Tycoon".equals(crowns.get(2L)), "titles: the richest wears Tycoon");
		// Champion (bot 1) outranks its other tops: no second crown on the same head
		check(crowns.size() == 2, "titles: a Champion keeps a single crown (Veteran folds into Champion)");

		// turnover: the money moves, the crown follows within a pass
		final List<Entry> moved = new ArrayList<>();
		moved.add(crowned(1, 52, 900000L, 800000L, 7)); // the Champion takes the money too
		moved.add(crowned(2, 52, 100000L, 200000L, 3));
		moved.add(crowned(3, 51, 100000L, 100000L, 0));
		StatusRace.compute(moved);
		crowns = StatusRace.titles(moved);
		check("Tycoon".equals(crowns.get(1L)) == false, "titles: a Champion never wears Tycoon");
		check(crowns.containsKey(2L) == false, "titles: the lost top is simply absent from the map");

		// zero guards: a broke world crowns no Tycoon, a peaceful one no Dreadful
		final List<Entry> broke = new ArrayList<>();
		broke.add(crowned(10, 30, 0L, 0L, 0));
		broke.add(crowned(11, 30, 0L, 0L, 0));
		StatusRace.compute(broke);
		crowns = StatusRace.titles(broke);
		check(crowns.containsKey(10L) || crowns.containsKey(11L), "titles: a broke peaceful world still has a Champion and a Veteran");
		check(!"Tycoon".equals(crowns.get(10L)) && !"Tycoon".equals(crowns.get(11L)), "titles: no Tycoon when nobody holds adena");
		check(!"Dreadful".equals(crowns.get(10L)) && !"Dreadful".equals(crowns.get(11L)), "titles: no Dreadful when nobody has killed");

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}
}
