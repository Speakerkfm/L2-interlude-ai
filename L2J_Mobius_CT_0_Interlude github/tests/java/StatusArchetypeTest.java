import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.Enchanting;
import org.l2jmobius.gameserver.livingpop.StatusArchetype;

/**
 * Standalone (no JUnit, no game server) regression harness for {@link StatusArchetype} and its
 * first real hook, the enchant gamble (BOT-2026-072): the kind is a pure derivation of the id
 * and the traits, the population splits along the trait weights, and a tycoon risks its weapon
 * far more often than anyone else.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes -cp "dist/libs/*" \
 *         "java/org/l2jmobius/gameserver/livingpop/StatusArchetype.java" \
 *         "tests/java/StatusArchetypeTest.java"
 *   java -cp "build/test-classes" StatusArchetypeTest
 * </pre>
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class StatusArchetypeTest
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

	private static int count(long seed, int n, BotTraits traits, StatusArchetype kind)
	{
		int hits = 0;
		for (long id = seed; id < (seed + n); id++)
		{
			if (StatusArchetype.of(id, traits) == kind)
			{
				hits++;
			}
		}
		return hits;
	}

	public static void main(String[] args)
	{
		System.out.println("StatusArchetypeTest");

		// stability: the same id and traits give the same kind, forever
		final BotTraits mixed = new BotTraits(40, 60, 30, 70, 50);
		final StatusArchetype first = StatusArchetype.of(12345L, mixed);
		boolean stable = true;
		for (int i = 0; i < 1000; i++)
		{
			stable &= StatusArchetype.of(12345L, mixed) == first;
		}
		check(stable, "the same id and traits keep one kind");

		// distribution follows the trait weights: aggression 70 vs greed 50 vs sociability 40
		final int n = 30_000;
		final int duelists = count(1_000_000L, n, mixed, StatusArchetype.DUELIST);
		final int tycoons = count(1_000_000L, n, mixed, StatusArchetype.TYCOON);
		final int warlords = count(1_000_000L, n, mixed, StatusArchetype.WARLORD);
		check((duelists > tycoons) && (tycoons > warlords), "weights order the lanes: duelist > tycoon > warlord");
		check((duelists + tycoons + warlords) == n, "every bot lands in exactly one lane");
		final double duelShare = duelists / (double) n;
		check((duelShare > 0.38) && (duelShare < 0.46), "70 of 160 makes duelists ~44%, got " + duelShare);

		// a flat personality still splits evenly, and a dominant trait nearly takes all
		final BotTraits flat = new BotTraits(0, 0, 0, 0, 0);
		final int flatDuelists = count(2_000_000L, n, flat, StatusArchetype.DUELIST);
		check(Math.abs(flatDuelists - (n / 3)) < (n / 50), "flat traits split into three even lanes");
		final BotTraits greedy = new BotTraits(1, 1, 1, 1, 100);
		final int greedyTycoons = count(3_000_000L, n, greedy, StatusArchetype.TYCOON);
		check(greedyTycoons > (n * 95 / 100), "greed 100 of 103 makes ~97% tycoons, got " + greedyTycoons);

		// the first hook: a tycoon risks its weapon far more than the flat 5% everyone had
		final BotTraits greedy2 = new BotTraits(10, 10, 10, 10, 100);
		final BotTraits calm = new BotTraits(100, 10, 10, 10, 1);
		int gambles = 0;
		int calmGambles = 0;
		int pressedGambles = 0;
		final int rolls = 100_000;
		for (long id = 5_000_000L; id < (5_000_000L + rolls); id++)
		{
			if (Enchanting.gambler(id, greedy2, 0))
			{
				gambles++;
			}
			if (Enchanting.gambler(id, calm, 0))
			{
				calmGambles++;
			}
			if (Enchanting.gambler(id, calm, 3))
			{
				pressedGambles++;
			}
		}
		final double tycoonShare = gambles / (double) rolls;
		check((tycoonShare > 0.10) && (tycoonShare < 0.14), "tycoons gamble at ~12%, got " + tycoonShare);
		final double calmShare = calmGambles / (double) rolls;
		check((calmShare > 0.03) && (calmShare < 0.07), "the calm keep the flat ~5%, got " + calmShare);
		final double pressedShare = pressedGambles / (double) rolls;
		check((pressedShare > 0.14) && (pressedShare < 0.20), "three rivals above press the calm to ~17%, got " + pressedShare);
		check(pressedShare > calmShare, "pressure raises the gamble, never lowers it");
		int capped = 0;
		for (long id = 6_000_000L; id < (6_000_000L + rolls); id++)
		{
			if (Enchanting.gambler(id, calm, 99))
			{
				capped++;
			}
		}
		final double cappedShare = capped / (double) rolls;
		check((cappedShare > 0.14) && (cappedShare < 0.20), "the cap keeps the pressed share at ~17% however deep, got " + cappedShare);

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}
}
