/*
 * Wi [PHASE-1.5] retreat-antizerg acceptance harness (spec docs/specs/phase-1/retreat-antizerg.md AC2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * §12.3 retreat signal: party HP below threshold, OR leader dead, OR enemy
 * numeric advantage beyond RETREAT_ENEMY_ADVANTAGE. Plus the §12.4 engage
 * jitter bounds (checked here as one deterministic function).
 */
public class RetreatSignalTest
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

	public static void main(String[] args)
	{
		final int hp = com.livingworlds.botai.config.BotAiConfig.RETREAT_HP_PCT;
		final double adv = com.livingworlds.botai.config.BotAiConfig.RETREAT_ENEMY_ADVANTAGE;

		// healthy, leader alive, even fight: no retreat
		check("calm", !com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(100, true, 6, 6), "even fight holds");

		// source 1: party HP
		check("hp-at", !com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(hp, true, 6, 6), "party HP == threshold holds (strict < per §12.3)");
		check("hp-below", com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(hp - 1, true, 6, 6), "party HP below threshold retreats");
		check("hp-above", !com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(hp + 1, true, 6, 6), "above threshold holds");
		check("hp-zero", com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(0, true, 6, 6), "wiped party retreats");

		// source 2: leader dead
		check("leader-dead", com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(100, false, 6, 6), "dead leader retreats even at full HP");
		check("leader-alive", !com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(100, true, 6, 6), "alive leader holds");

		// source 3: numeric advantage (strictly beyond the multiplier)
		final int party = 4;
		final int atLimit = (int) (party * adv); // 6 when adv=1.5
		final int beyond = atLimit + 1;
		check("advantage-at", !com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(100, true, party, atLimit), "at the limit holds (not >)");
		check("advantage-beyond", com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(100, true, party, beyond), "beyond the limit retreats");
		check("no-enemies", !com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(100, true, party, 0), "no enemies holds");

		// degenerate inputs never throw
		try
		{
			com.livingworlds.botai.layers.RetreatSignal.shouldRetreat(-1, false, 0, -5);
			check("degenerate", true, "");
		}
		catch (Throwable e)
		{
			check("degenerate", false, "threw: " + e);
		}

		// engage jitter bounds (§12.4): 200..800 ms, deterministic per bot
		final int min = com.livingworlds.botai.config.BotAiConfig.ENGAGE_JITTER_MIN_MS;
		final int max = com.livingworlds.botai.config.BotAiConfig.ENGAGE_JITTER_MAX_MS;
		boolean inBounds = true;
		boolean varied = false;
		int first = com.livingworlds.botai.layers.EngageJitter.ms(1L);
		for (long id = 1; id <= 500; id++)
		{
			final int j = com.livingworlds.botai.layers.EngageJitter.ms(id);
			inBounds &= (j >= min) && (j <= max);
			varied |= j != first;
		}
		check("jitter-bounds", inBounds, "jitter must stay within [" + min + "," + max + "]");
		check("jitter-varied", varied, "different bots should jitter differently");
		check("jitter-deterministic", com.livingworlds.botai.layers.EngageJitter.ms(42L) == com.livingworlds.botai.layers.EngageJitter.ms(42L), "same bot, same jitter");

		System.out.println(_failures == 0 ? "RetreatSignalTest OK (0 failures)" : "RetreatSignalTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
