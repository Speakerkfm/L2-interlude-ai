/**
 * Wi 2.3 red harness: hostility source priority and grudge boost (§4.3, §6.2).
 */
public class HostilityClassifierTest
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
		final var C = com.livingworlds.botai.layers.HostilityClassifier.class;

		// no sources -> NONE, no boost
		var r = com.livingworlds.botai.layers.HostilityClassifier.classify(false, 0, false, 0, false, 0);
		check("none", r.reason() == com.livingworlds.botai.layers.HostilityReason.NONE && r.grudgeBoost() == 0, "empty world must be NONE");

		// single sources
		check("war", com.livingworlds.botai.layers.HostilityClassifier.classify(true, 0, false, 0, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.CLAN_WAR, "war");
		check("grudge", com.livingworlds.botai.layers.HostilityClassifier.classify(false, 1, false, 0, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.GRUDGE, "grudge");
		check("contest", com.livingworlds.botai.layers.HostilityClassifier.classify(false, 0, true, 0, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.SPOT_CONTEST, "contest");
		check("flag", com.livingworlds.botai.layers.HostilityClassifier.classify(false, 0, false, 1, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.FLAGGED_PK, "pvp flag");

		// priority: grudge outranks war; war outranks contest; contest outranks flag
		check("prio-grudge", com.livingworlds.botai.layers.HostilityClassifier.classify(true, 2, false, 0, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.GRUDGE, "grudge beats war");
		check("prio-war", com.livingworlds.botai.layers.HostilityClassifier.classify(true, 0, true, 0, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.CLAN_WAR, "war beats contest");
		check("prio-contest", com.livingworlds.botai.layers.HostilityClassifier.classify(false, 0, true, 1, false, 0).reason() == com.livingworlds.botai.layers.HostilityReason.SPOT_CONTEST, "contest beats flag");

		// ambush outranks everything
		check("prio-ambush", com.livingworlds.botai.layers.HostilityClassifier.classify(true, 3, true, 1, true, 0).reason() == com.livingworlds.botai.layers.HostilityReason.AMBUSH, "ambush beats all");

		// grudge boost: severity sum, capped at 5
		check("boost-1", com.livingworlds.botai.layers.HostilityClassifier.classify(false, 1, false, 0, false, 0).grudgeBoost() == 1, "severity 1");
		check("boost-cap", com.livingworlds.botai.layers.HostilityClassifier.classify(false, 9, false, 0, false, 0).grudgeBoost() == 5, "cap at 5");
		// boost applies even when another source won the reason slot
		check("boost-cross", com.livingworlds.botai.layers.HostilityClassifier.classify(true, 2, false, 0, false, 0).grudgeBoost() == 2, "war reason keeps grudge boost");

		System.out.println(_failures == 0 ? "HostilityClassifierTest OK (0 failures)" : "HostilityClassifierTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
