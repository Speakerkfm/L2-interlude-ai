/*
 * Wi [PHASE-1.6] pursue acceptance harness (spec docs/specs/phase-1/pursue.md AC2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * §9.8.2 pursuit: a target that left the knownlist is chased toward its last
 * seen position for at most pursuitMaxSec; then the bot breaks it off "like a
 * player" and the next scoring target takes over (§12.4 overkill already
 * reroutes). Pure decision function, no game types.
 */
public class PursuitTest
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
		final var P = com.livingworlds.botai.layers.Pursuit.class;
		final int maxSec = com.livingworlds.botai.config.BotAiConfig.PURSUIT_MAX_SEC;
		final long maxMs = maxSec * 1000L;

		// decision matrix
		check("visible", P.decide(true, false, 0, maxSec) == com.livingworlds.botai.layers.Pursuit.Verdict.CONTINUE, "visible target keeps fighting");
		check("lost-fresh", P.decide(false, true, maxMs - 1, maxSec) == com.livingworlds.botai.layers.Pursuit.Verdict.CONTINUE, "recently lost target is chased");
		check("lost-expired", P.decide(false, true, maxMs, maxSec) == com.livingworlds.botai.layers.Pursuit.Verdict.BREAK, "at pursuitMaxSec the chase ends");
		check("lost-stale", P.decide(false, true, maxMs + 1, maxSec) == com.livingworlds.botai.layers.Pursuit.Verdict.BREAK, "past pursuitMaxSec too");
		check("never-pursued", P.decide(false, false, 0, maxSec) == com.livingworlds.botai.layers.Pursuit.Verdict.BREAK, "nothing to chase -> break immediately");
		check("visible-elapsed", P.decide(true, true, maxMs * 5, maxSec) == com.livingworlds.botai.layers.Pursuit.Verdict.CONTINUE, "visibility ignores the clock");

		// alive() agrees with decide
		check("alive-fresh", P.alive(System.currentTimeMillis() - 1000, System.currentTimeMillis(), maxSec), "1 s in a 10 s chase is alive");
		check("alive-expired", !P.alive(System.currentTimeMillis() - maxMs, System.currentTimeMillis(), maxSec), "10 s in a 10 s chase is over");

		// degenerate inputs never throw
		try
		{
			P.decide(false, true, -1, maxSec);
			P.decide(false, true, Long.MAX_VALUE, 0);
			P.alive(0, 0, 0);
			check("degenerate", true, "");
		}
		catch (Throwable e)
		{
			check("degenerate", false, "threw: " + e);
		}

		System.out.println(_failures == 0 ? "PursuitTest OK (0 failures)" : "PursuitTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
