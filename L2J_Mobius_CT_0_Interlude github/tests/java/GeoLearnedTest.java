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

		// blocked TTL expiry
		g2.expireBlocked(0); // everything older than now=0 -> expired
		check("blocked expires by TTL", !g2.edgeBlocked("b", "c", 3));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
