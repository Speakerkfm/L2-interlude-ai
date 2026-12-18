import com.livingworlds.botai.director.*;

import java.util.List;

/**
 * Wi 5.6 red harness: learned-routing decisions over the anchor graph.
 * Game-free, main()-convention.
 */
public class GeoRouterTest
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
		// A(0,0) B(7000,0) C(14000,0) D(21000,0): neighbours within 8k
		List<GeoLearned.Anchor> anchors = List.of(new GeoLearned.Anchor("a", 0, 0, 0), new GeoLearned.Anchor("b", 7000, 0, 0), new GeoLearned.Anchor("c", 14000, 0, 0), new GeoLearned.Anchor("d", 21000, 0, 0));
		GeoLearned learned = new GeoLearned();
		GeoRouter r = new GeoRouter(anchors, learned, 8000, 15000);

		List<String> route = r.route("a", "d");
		check("route across the chain", route != null && route.size() == 4 && route.get(0).equals("a") && route.get(3).equals("d"));

		// blocked edge b-c fails out (3-strike semantics)
		learned.edgeFailed("b", "c");
		learned.edgeFailed("b", "c");
		learned.edgeFailed("b", "c");
		List<String> detour = r.route("a", "d");
		check("blocked edge -> no path -> GK fallback signal", detour == null || detour.isEmpty());

		// short hop stays direct (<=15k needs no routing)
		GeoLearned fresh = new GeoLearned();
		GeoRouter r2 = new GeoRouter(anchors, fresh, 8000, 15000);
		List<String> short1 = r2.route("a", "b");
		check("short hop direct", short1 != null && short1.size() == 2);

		// M8 (movement stability): a blocked DIRECT hop must not be handed out
		// by the short-circuit — wastelands-5 -> wastelands-1 is 4k, the edge
		// is dead, and the direct pair walked bots into 102 cannot-path fails
		// in 10 minutes. Expect GK fallback (empty), not the doomed pair.
		GeoLearned dead = new GeoLearned();
		dead.edgeFailed("a", "b");
		dead.edgeFailed("a", "b");
		dead.edgeFailed("a", "b");
		GeoRouter r3 = new GeoRouter(anchors, dead, 8000, 15000);
		List<String> doomed = r3.route("a", "b");
		check("m8 blocked direct hop -> no route", doomed == null || doomed.isEmpty());

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
