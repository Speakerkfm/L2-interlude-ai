/*
 * Wi [PHASE-1.5] safe-point acceptance harness (spec docs/specs/phase-1/retreat-antizerg.md AC4).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * §12.3 safePoint: a regroup point on the ray away from the hostile, at
 * RETREAT_SAFE_DIST — farther from the enemy than the bot itself is, on the
 * same side of the field, deterministic.
 */
public class SafePointTest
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
		final int dist = com.livingworlds.botai.config.BotAiConfig.RETREAT_SAFE_DIST;

		// hostile east of the bot: safe point must be further west
		final var sp = com.livingworlds.botai.layers.SafePoint.of(0, 0, 0, 1000, 0, 0);
		check("farther", sp.x() < 0, "safe point must lie away from the hostile (x=" + sp.x() + ")");
		check("distance", Math.abs(sp.x()) <= dist + 1, "safe point at ~RETREAT_SAFE_DIST (x=" + sp.x() + ")");
		check("same-plane", sp.y() == 0 && sp.z() == 0, "straight ray keeps the plane");
		check("deterministic", sp.equals(com.livingworlds.botai.layers.SafePoint.of(0, 0, 0, 1000, 0, 0)), "same inputs, same point");

		// hostile north-east: point goes south-west
		final var sp2 = com.livingworlds.botai.layers.SafePoint.of(5000, 5000, -100, 9000, 9000, -100);
		check("diagonal", sp2.x() < 5000 && sp2.y() < 5000, "diagonal retreat away from the north-east hostile (x=" + sp2.x() + " y=" + sp2.y() + ")");

		// bot exactly on the hostile: no direction — falls back to a deterministic offset, never NaN
		final var sp3 = com.livingworlds.botai.layers.SafePoint.of(100, 100, 0, 100, 100, 0);
		check("coincident", (sp3.x() == 100 + dist) && (sp3.y() == 100), "coincident -> fixed east offset (x=" + sp3.x() + ")");

		System.out.println(_failures == 0 ? "SafePointTest OK (0 failures)" : "SafePointTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
