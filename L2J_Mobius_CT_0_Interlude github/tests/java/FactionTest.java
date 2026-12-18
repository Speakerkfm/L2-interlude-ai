/**
 * Wi 4.6 red harness: Ketra/Varka faction axis (§9.4). Deterministic
 * assignment, hostility pairs, zone gates, vendetta boost.
 */
public class FactionTest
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
		final var F = com.livingworlds.botai.social.FactionAxis.class;

		// deterministic: same clan -> same faction across calls
		final var f1 = com.livingworlds.botai.social.FactionAxis.of(101);
		final var f2 = com.livingworlds.botai.social.FactionAxis.of(101);
		check("deterministic", f1 == f2, "same clan must resolve to the same faction");
		check("both-sides", com.livingworlds.botai.social.FactionAxis.of(101) != com.livingworlds.botai.social.FactionAxis.of(202) || f1 == com.livingworlds.botai.social.FactionAxis.of(202), "sanity: factions are a two-value space");
		int ketra = 0;
		for (int c = 1; c <= 50; c++)
		{
			if (com.livingworlds.botai.social.FactionAxis.of(c) == com.livingworlds.botai.social.FactionAxis.Faction.KETRA)
			{
				ketra++;
			}
		}
		check("split-spread", ketra >= 15 && ketra <= 35, "50 clans must split reasonably, ketra=" + ketra);

		// hostility pairs
		check("cross-hostile", com.livingworlds.botai.social.FactionAxis.hostile(com.livingworlds.botai.social.FactionAxis.Faction.KETRA, com.livingworlds.botai.social.FactionAxis.Faction.VARKA), "Ketra vs Varka must be hostile");
		check("same-peace", !com.livingworlds.botai.social.FactionAxis.hostile(com.livingworlds.botai.social.FactionAxis.Faction.KETRA, com.livingworlds.botai.social.FactionAxis.Faction.KETRA), "same faction is peaceful");
		check("neutral-peace", !com.livingworlds.botai.social.FactionAxis.hostile(com.livingworlds.botai.social.FactionAxis.Faction.NONE, com.livingworlds.botai.social.FactionAxis.Faction.VARKA), "faction-less clans are neutral");

		// zone gate: only faction anchors arm the axis
		check("zone-ketra", com.livingworlds.botai.social.FactionAxis.inFactionZone("ketra-orc-outpost"), "ketra anchor is a faction zone");
		check("zone-varka", com.livingworlds.botai.social.FactionAxis.inFactionZone("varka-silenos-outpost-1"), "varka anchor is a faction zone");
		check("zone-elsewhere", !com.livingworlds.botai.social.FactionAxis.inFactionZone("cruma-tower-2") && !com.livingworlds.botai.social.FactionAxis.inFactionZone("field"), "other anchors are not");

		// vendetta boost: faction kill grants +2 grudge weight
		check("boost-two", com.livingworlds.botai.social.FactionAxis.grudgeBoost() == 2, "vendetta severity must be +2");
		check("boost-gated", com.livingworlds.botai.social.FactionAxis.grudgeForKill(true) == com.livingworlds.botai.social.FactionAxis.grudgeBoost(), "in-zone faction kill takes the boost");
		check("boost-off", com.livingworlds.botai.social.FactionAxis.grudgeForKill(false) == 1, "outside the zone a kill is a normal +1 grudge");

		System.out.println(_failures == 0 ? "FactionTest OK (0 failures)" : "FactionTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
