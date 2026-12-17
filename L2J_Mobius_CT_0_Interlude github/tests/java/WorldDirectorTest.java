import com.livingworlds.botai.director.*;

import java.util.List;

/**
 * Wi 5.1 red harness: anti-snowball + event swing decisions (TDD §10.2-10.3).
 * Game-free, main()-convention.
 */
public class WorldDirectorTest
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
		// --- snowball regime: gini 0.60 over alert 0.45 ---
		WorldDirector d = new WorldDirector(0.45, 1);
		List<WorldDirector.Action> hot = d.decide(new WorldMetrics.Snapshot(0.60, new double[]
		{ 90, 30, 20, 10, 5 }, 20, 20, 5, 3, 2, 0.10, 0.5));
		boolean threat = hot.stream().anyMatch(a -> a.type == WorldDirector.ActionType.THREAT_BRIEF);
		boolean hotSpot = hot.stream().anyMatch(a -> a.type == WorldDirector.ActionType.HOT_SPOT);
		check("snowball: threat brief injected for neighbours", threat);
		check("snowball: weakest clan gets HOT_SPOT", hotSpot);
		check("threat targets not the top clan itself", hot.stream().filter(a -> a.type == WorldDirector.ActionType.THREAT_BRIEF).allMatch(a -> a.clanId != 0));

		// --- calm regime: gini 0.25, no sticky leader ---
		WorldDirector calm = new WorldDirector(0.45, 1);
		List<WorldDirector.Action> none = calm.decide(new WorldMetrics.Snapshot(0.25, new double[]
		{ 30, 28, 27, 26 }, 20, 20, 5, 3, 2, 0.10, 0.5));
		check("calm world: zero interventions", none.isEmpty());

		// --- event concurrency: max 1 while active ---
		WorldDirector ev = new WorldDirector(0.45, 1);
		List<WorldDirector.Action> two = ev.decide(new WorldMetrics.Snapshot(0.60, new double[]
		{ 90, 30, 20, 10, 5 }, 20, 20, 5, 3, 2, 0.10, 0.5));
		long events = two.stream().filter(a -> a.type != WorldDirector.ActionType.THREAT_BRIEF).count();
		check("max 1 swing event at a time", events <= 1);
		// second cycle while event alive -> no new event
		List<WorldDirector.Action> again = ev.decide(new WorldMetrics.Snapshot(0.60, new double[]
		{ 90, 30, 20, 10, 5 }, 20, 20, 5, 3, 2, 0.10, 0.5));
		long events2 = again.stream().filter(a -> a.type != WorldDirector.ActionType.THREAT_BRIEF).count();
		check("no second event while active", events2 == 0);

		// --- KPI deficit picks an event type: mass battles starved -> DOUBLE_WAR ---
		WorldDirector kpi = new WorldDirector(0.45, 1);
		List<WorldDirector.Action> dw = kpi.decide(new WorldMetrics.Snapshot(0.30, new double[]
		{ 30, 28, 27, 26 }, 20, 20, 0, 0, 2, 0.10, 0.5));
		check("starved mass battles -> DOUBLE_WAR event", dw.stream().anyMatch(a -> a.type == WorldDirector.ActionType.DOUBLE_WAR));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
