import com.livingworlds.botai.director.*;

/**
 * Wi 5.6 red harness: the learned-geo store (json roundtrip, edge stats,
 * blocked TTL, anchor EMA drift). Game-free, main()-convention.
 */
public class GeoLearnedTest
{
	static int failures = 0;

	static void check(String name, boolean ok)
	{
		System.out.println((ok ? "PASS " : "FAIL ") + name);
		if (!ok)
		{
			failures++;
		}
	}


	static Object field(Object o, String name)
	{
		try
		{
			final java.lang.reflect.Field fld = o.getClass().getDeclaredField(name);
			fld.setAccessible(true);
			return fld.get(o);
		}
		catch (Exception e)
		{
			throw new RuntimeException(e);
		}
	}

	static int fieldSize(Object o, String name)
	{
		return ((java.util.Map<?, ?>) field(o, name)).size();
	}
	public static void main(String[] args) throws Exception
	{
		java.nio.file.Path tmp = java.nio.file.Files.createTempFile("geo-learned", ".json");
		GeoLearned g = new GeoLearned();
		g.load(tmp);

		g.edgeSucceeded("a", "b", 9000);
		g.edgeSucceeded("a", "b", 11000);
		check("edge p50 time", g.edgeP50Ms("a", "b") >= 9000 && g.edgeP50Ms("a", "b") <= 11000);
		check("edge count", g.edgeCount("a", "b") == 2);

		g.edgeFailed("b", "c");
		g.edgeFailed("b", "c");
		check("edge fail-rate 100%", g.edgeFailRate("b", "c") > 0.99);
		check("edge not blocked at 2 fails", !g.edgeBlocked("b", "c", 3));
		g.edgeFailed("b", "c");
		check("edge blocked at 3+ fails", g.edgeBlocked("b", "c", 3));

		// arrival drift: EMA toward the median arrival cell
		g.arrival("a", 120, 240);
		g.arrival("a", 140, 260);
		g.arrival("a", 160, 280);
		double[] drifted = g.driftedAnchor("a", 100, 200, 0.25);
		check("drift moves toward arrivals", drifted[0] > 100 && drifted[1] > 200);
		check("drift is EMA-bounded", drifted[0] < 160 && drifted[1] < 280);

		g.save(tmp);
		GeoLearned g2 = new GeoLearned();
		g2.load(tmp);
		check("json roundtrip keeps edges", g2.edgeCount("a", "b") == 2);
		check("json roundtrip keeps arrivals", g2.driftedAnchor("a", 100, 200, 0.25)[0] > 100);

		// blocked TTL expiry (sleep first: the strike and the expiry check must
		// not share a millisecond - delta > 0 is the whole signal here)
		try
		{
			Thread.sleep(2L);
		}
		catch (InterruptedException ie)
		{
		}
		g2.expireBlocked(0); // everything older than now=0 -> expired
		check("blocked expires by TTL", !g2.edgeBlocked("b", "c", 3));

		// stuck cells (stage 1): strikes -> blocked, TTL decay, persistence
		long now = System.currentTimeMillis();
		g.stuckStrike(1073, 890, now);
		g.stuckStrike(1073, 890, now);
		check("stuck cell needs 3 strikes", !g.stuckBlocked(1073, 890, now, 60_000L));
		g.stuckStrike(1073, 890, now);
		check("stuck cell blocked at 3", g.stuckBlocked(1073, 890, now, 60_000L));
		check("stuck cell blocked is ttl-bounded", !g.stuckBlocked(1073, 890, now + 120_000L, 60_000L));

		// learned escapes (stage 2): best vector wins, survives roundtrip
		check("no escape for unknown cell", g.bestEscape(1073, 890) == null);
		g.escapeFreed(1073, 890, 256, -128);
		g.escapeFreed(1073, 890, 256, -128);
		g.escapeFreed(1073, 890, -300, 20);
		int[] esc = g.bestEscape(1073, 890);
		check("best escape vector wins", esc != null && esc[0] == 256 && esc[1] == -128);

		g.save(tmp);
		GeoLearned g3 = new GeoLearned();
		g3.load(tmp);
		check("json roundtrip keeps stuck cells", g3.stuckBlocked(1073, 890, now, 60_000L));
		check("json roundtrip keeps escapes", g3.bestEscape(1073, 890) != null && g3.bestEscape(1073, 890)[0] == 256);


		// --- §10 map-growth: arrival cells keep a rolling window per anchor ---
		GeoLearned g10 = new GeoLearned();
		for (int i = 0; i < 30; i++)
		{
			g10.arrival("drift", i * 100L, 0L);
		}
		final java.util.List<?> kept = (java.util.List<?>) ((java.util.Map<?, ?>) field(g10, "_arrivals")).get("drift");
		check("arrivals-capped", (kept != null) && (kept.size() == 16));
		check("arrivals-keep-recent", (kept != null) && (((long[]) kept.get(0))[0] == 1400L));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
