import com.livingworlds.botai.mind.*;
import java.util.*;

/**
 * M43 cluster harness (game-free): the cruma belt is one cluster — deaths at
 * neighbouring towers accumulate on one key, and cluster exclusion empties
 * the whole belt from the re-pick pool. Slice #7: Halidil died 15x across
 * tower-5/8/9 without tripping the 3-in-30min anchor counter.
 */
public class AnchorClusterTest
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
	static String id(Set<String> cluster)
	{
		return cluster.stream().min(String::compareTo).orElseThrow();
	}

	public static void main(String[] args)
	{
		final List<Anchor> anchors = List.of(
			new Anchor("cruma-tower-5", 30, 50, 1.0, 13500, 114000, -3000),
			new Anchor("cruma-tower-8", 30, 50, 1.0, 13800, 115000, -3000),
			new Anchor("cruma-tower-9", 30, 50, 1.0, 13300, 115800, -3000),
			new Anchor("ant-nest-2", 25, 40, 1.0, -9000, 90000, -3000),
			new Anchor("wastelands-1", 35, 55, 1.0, 16000, 10000, -3000));

		final int r = 4000;
		final Anchor t5 = anchors.get(0);
		final Anchor t8 = anchors.get(1);
		final Anchor t9 = anchors.get(2);

		// cluster membership: the three towers collapse, distant anchors do not
		final Set<String> belt = AnchorCluster.around(anchors, t5, r);
		check("tower-5 cluster = the belt", belt.equals(Set.of("cruma-tower-5", "cruma-tower-8", "cruma-tower-9")));
		check("tower-8 same identity", id(AnchorCluster.around(anchors, t8, r)).equals(id(belt)));
		check("distant anchor is alone", AnchorCluster.around(anchors, anchors.get(3), r).equals(Set.of("ant-nest-2")));
		// M44 region: leaving excludes the whole named belt, even beyond the
		// radius (tower-2 at the chain's far end), never other regions
		check("region strips the tail number", AnchorCluster.regionOf("cruma-tower-8").equals("cruma-tower"));
		check("no tail number stays whole", AnchorCluster.regionOf("cruma-tower").equals("cruma-tower"));
		final Anchor t2 = new Anchor("cruma-tower-2", 30, 50, 1.0, 17000, 111000, -3000); // ~5.7k from tower-5: outside the radius
		final List<Anchor> chain = new ArrayList<>(anchors);
		chain.add(t2);
		check("leaving covers the far end of the belt", AnchorCluster.leaving(chain, t5, r).contains("cruma-tower-2"));
		check("leaving still excludes other regions", !AnchorCluster.leaving(chain, t5, r).contains("ant-nest-2"));
		check("leaving includes the radius cluster", AnchorCluster.leaving(chain, t5, r).containsAll(Set.of("cruma-tower-5", "cruma-tower-8", "cruma-tower-9")));

		// deaths across the belt accumulate on the cluster identity
		final VictimCamp v = new VictimCamp(3, 30);
		final long t0 = 1_700_000_000_000L;
		check("belt death 1 (tower-5)", !v.strike(id(belt), t0));
		check("belt death 2 (tower-8, same key)", !v.strike(id(AnchorCluster.around(anchors, t8, r)), t0 + 60_000L));
		check("belt death 3 (tower-9) trips", v.strike(id(AnchorCluster.around(anchors, t9, r)), t0 + 120_000L));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
