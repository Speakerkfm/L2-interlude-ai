import com.livingworlds.botai.director.*;

import java.util.ArrayList;
import java.util.List;

/**
 * Wi 5.1 red harness: world metrics (TDD §10.1). Game-free, main()-convention.
 */
public class WorldMetricsTest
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

	public static void main(String[] args)
	{
		// --- gini of clan power ---
		check("gini equal clans = 0", Math.abs(WorldMetrics.gini(new double[]
		{ 10, 10, 10, 10 })) < 1e-9);
		double monopoly = WorldMetrics.gini(new double[]
		{ 40, 0, 0, 0 });
		check("gini monopoly ~0.75", monopoly > 0.70 && monopoly < 0.80);
		double skewed = WorldMetrics.gini(new double[]
		{ 50, 20, 20, 5, 5 });
		check("gini skewed in (0.30,0.45)", skewed > 0.30 && skewed < 0.45);

		// --- incidents from event windows ---
		long now = 1_700_000_000_000L;
		List<WorldMetrics.Incident> incs = new ArrayList<>();
		for (int i = 0; i < 12; i++)
		{
			// 8 in the last hour (6 of them low tier), 4 older than the window
			incs.add(new WorldMetrics.Incident(now - (i < 8 ? 3_600_000L - i : 7_200_000L + i), i < 6, 4));
		}
		check("incidents/h sliding window = 8", WorldMetrics.incidentsPerHour(incs, now, 60) == 8);
		check("low-tier incidents = 6", WorldMetrics.incidentsPerHour(incs, now, 60, true) == 6);

		// --- player kill share alert (§10.4 monitoring, no auto-limit) ---
		check("kill share at alert fires", WorldMetrics.killShareAlert(0.40, 0.40));
		check("kill share below alert silent", !WorldMetrics.killShareAlert(0.31, 0.40));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
