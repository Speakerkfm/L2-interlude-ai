/*
 * Wi [PHASE-1.4] discipline acceptance harness (spec docs/specs/phase-1/assist-protocol.md AC3).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Discipline: the §12.2 probabilistic order-following — a member follows the
 * leader's focus call with probability p; imperfection is allowed. Seeded per
 * (botId, bucket) so the same world state yields the same decisions.
 */
public class DisciplineTest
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
		// boundaries
		check("always", com.livingworlds.botai.layers.Discipline.follows(1L, 0, 1.0), "p=1 must always follow");
		check("never", !com.livingworlds.botai.layers.Discipline.follows(1L, 0, 0.0), "p=0 must never follow");

		// frequency on 10k seeded rolls within +-2 points
		for (double p : new double[]
		{
			0.25, 0.5, 0.75, 0.9
		})
		{
			int follows = 0;
			final int n = 10_000;
			for (int i = 0; i < n; i++)
			{
				if (com.livingworlds.botai.layers.Discipline.follows(42L, i, p))
				{
					follows++;
				}
			}
			final double freq = follows / (double) n;
			check("freq-" + p, Math.abs(freq - p) <= 0.02, String.format("p=%.2f freq=%.4f", p, freq));
		}

		// determinism: same seed inputs -> same decisions
		boolean same = true;
		for (int i = 0; i < 1000; i++)
		{
			if (com.livingworlds.botai.layers.Discipline.follows(7L, i, 0.6) != com.livingworlds.botai.layers.Discipline.follows(7L, i, 0.6))
			{
				same = false;
				break;
			}
		}
		check("deterministic", same, "same inputs must decide alike");

		// distribution across bots (different ids should differ somewhere)
		int diff = 0;
		for (int i = 0; i < 1000; i++)
		{
			if (com.livingworlds.botai.layers.Discipline.follows(1L, i, 0.5) != com.livingworlds.botai.layers.Discipline.follows(2L, i, 0.5))
			{
				diff++;
			}
		}
		check("bot-varied", diff > 100, "different bots should decide differently sometimes (diff=" + diff + ")");

		// clamping outside [0,1]
		check("clamp-high", com.livingworlds.botai.layers.Discipline.follows(1L, 0, 5.0), "p>1 clamps to always");
		check("clamp-low", !com.livingworlds.botai.layers.Discipline.follows(1L, 0, -5.0), "p<0 clamps to never");

		System.out.println(_failures == 0 ? "DisciplineTest OK (0 failures)" : "DisciplineTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
