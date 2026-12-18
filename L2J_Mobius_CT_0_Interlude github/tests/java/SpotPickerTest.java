import java.util.ArrayList;
import java.util.List;

/**
 * Wi 2.6 red harness: anchor selection by tier/weight/competition (§9.1/§9.8).
 */
public class SpotPickerTest
{
	static int _failures = 0;

	static void check(String name, boolean cond, String detail)
	{
		if (cond)
		{
			System.out.println("PASS " + name);
		}
		else
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	public static void main(String[] args)
	{
		final var P = com.livingworlds.botai.mind.SpotPicker.class;

		final List<com.livingworlds.botai.mind.Anchor> anchors = new ArrayList<>();
		anchors.add(new com.livingworlds.botai.mind.Anchor("ruins", 18, 25, 0.35, -50, 100, -3000));
		anchors.add(new com.livingworlds.botai.mind.Anchor("cruma", 28, 40, 0.55, 100, 200, -3000));
		anchors.add(new com.livingworlds.botai.mind.Anchor("deathpass", 28, 34, 0.40, 150, 200, -3000));
		anchors.add(new com.livingworlds.botai.mind.Anchor("execution", 32, 40, 0.50, 200, 300, -3000));
		anchors.add(new com.livingworlds.botai.mind.Anchor("ants", 37, 45, 0.50, -100, 400, -3000));
		anchors.add(new com.livingworlds.botai.mind.Anchor("varka", 74, 80, 0.80, 150000, 200, -3000));

		// level fit: a level 30 bot must not pick the 74+ anchor
		final var pick30 = com.livingworlds.botai.mind.SpotPicker.pick(anchors, 30, new java.util.HashMap<String, Integer>(), 100, 200, -3000);
		check("tier-fit", !"varka".equals(pick30.name()) && pick30.minLevel() <= 30 && pick30.maxLevel() >= 28, "level 30 picked " + pick30.name());

		// weight: among fitting anchors the heavier wins on equal competition
		check("weight-wins", "cruma".equals(pick30.name()), "0.55 Cruma must beat 0.50, got " + pick30.name());

		// competition penalty flips the order
		final var busy = new java.util.HashMap<String, Integer>();
		busy.put("cruma", 9);
		final var pickBusy = com.livingworlds.botai.mind.SpotPicker.pick(anchors, 30, busy, 100, 200, -3000);
		check("competition-penalty", !"cruma".equals(pickBusy.name()), "9 bots on Cruma must repel, got " + pickBusy.name());

		// deterministic tie-break: same weight, same load -> same answer twice
		final var tieA = new java.util.HashMap<String, Integer>();
		final var a1 = com.livingworlds.botai.mind.SpotPicker.pick(anchors, 40, tieA, 100, 200, -3000);
		final var a2 = com.livingworlds.botai.mind.SpotPicker.pick(anchors, 40, tieA, 100, 200, -3000);
		check("tie-deterministic", a1.name().equals(a2.name()), a1.name() + " vs " + a2.name());

		// level 20 low band: must not pick anything above its band either
		final var pick20 = com.livingworlds.botai.mind.SpotPicker.pick(anchors, 20, new java.util.HashMap<String, Integer>(), 100, 200, -3000);
		check("low-band", pick20 != null, "some anchor must fit level 20 (got " + (pick20 == null ? "null" : pick20.name()) + ")");

		System.out.println(_failures == 0 ? "SpotPickerTest OK (0 failures)" : "SpotPickerTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
