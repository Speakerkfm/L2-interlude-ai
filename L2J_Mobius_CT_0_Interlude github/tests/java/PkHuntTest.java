/**
 * Wi 4.4 red harness: PK-hunt planning core (§9.6). Game-free rolls, anchor
 * selection by foreign presence, eligibility gates.
 */
public class PkHuntTest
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
		final var P = com.livingworlds.botai.mind.PkPlan.class;

		// shouldPatrol: aggression gate
		check("aggression-gate", !com.livingworlds.botai.mind.PkPlan.shouldPatrol(0.3, 0, 0, 6, 1.0), "aggression below the gate must never patrol");
		// roll: stand rate 6.0/h must fire within two hours of minute slots
		boolean rolled = false;
		for (int m = 0; m < 120; m++)
		{
			if (com.livingworlds.botai.mind.PkPlan.shouldPatrol(0.9, 0, m, 5, 6.0))
			{
				rolled = true;
				break;
			}
		}
		check("roll-fires", rolled, "rate 6.0/h must fire within 120 minute slots");
		// zero rate never
		boolean never = true;
		for (int m = 0; m < 120; m++)
		{
			if (com.livingworlds.botai.mind.PkPlan.shouldPatrol(0.9, 0, m, 6, 0.0))
			{
				never = false;
			}
		}
		check("zero-rate-never", never, "rate 0 must never patrol");
		// cooldown: last patrol 30 min ago with 45 min cooldown -> no
		final long now = 100_000_000L;
		final long cdMs = com.livingworlds.botai.config.BotAiConfig.PK_HUNT_COOLDOWN_MIN * 60_000L;
		check("cooldown-holds", !com.livingworlds.botai.mind.PkPlan.cooldownOk(1L, now, java.util.Map.of(1L, now - cdMs + 1000), cdMs), "cooldown window must hold");
		check("cooldown-free", com.livingworlds.botai.mind.PkPlan.cooldownOk(1L, now, java.util.Map.of(1L, now - cdMs - 1000), cdMs), "cooldown must expire");

		// anchor choice: prefer foreign presence, own tier
		final java.util.Map<String, Integer> occ = new java.util.HashMap<>();
		occ.put("ruins-of-agony-1", 2);
		occ.put("wastelands-2", 0);
		occ.put("cruma-tower-2", 3);
		final var anchors = java.util.List.of(
			new com.livingworlds.botai.mind.PkPlan.AnchorOpt("ruins-of-agony-1", 18, 25, 100, 100),
			new com.livingworlds.botai.mind.PkPlan.AnchorOpt("wastelands-2", 20, 26, 500, 500),
			new com.livingworlds.botai.mind.PkPlan.AnchorOpt("cruma-tower-2", 28, 40, 9000, 9000));
		final var pick = com.livingworlds.botai.mind.PkPlan.pickAnchor(anchors, occ, 22, 100, 100);
		check("presence-priority", pick != null && pick.name().equals("ruins-of-agony-1"), "level 22 must pick the nearest busy 18-25 anchor, got " + pick);
		final var pickIdleOnly = com.livingworlds.botai.mind.PkPlan.pickAnchor(anchors, java.util.Map.of("ruins-of-agony-1", 0, "cruma-tower-2", 0), 22, 100, 100);
		check("busy-only", pickIdleOnly == null, "no busy anchors in tier means no patrol target, got " + pickIdleOnly);
		final var pickNoOcc = com.livingworlds.botai.mind.PkPlan.pickAnchor(anchors, occ, 40, 100, 100);
		check("tier-filter", pickNoOcc != null && pickNoOcc.name().equals("cruma-tower-2"), "level 40 must pick the busy cruma anchor, got " + pickNoOcc);
		final var none = com.livingworlds.botai.mind.PkPlan.pickAnchor(java.util.List.of(), occ, 30, 0, 0);
		check("empty-pool", none == null, "empty pool yields no patrol target");

		// victim gates
		check("victim-min-level", !com.livingworlds.botai.mind.PkPlan.victimOk(15, 1, 30, false), "level 15 is below the 20 floor");
		check("victim-tier-gap", !com.livingworlds.botai.mind.PkPlan.victimOk(25, 1, 70, false), "25 vs 70 is beyond the tier window");
		check("victim-peaceful", !com.livingworlds.botai.mind.PkPlan.victimOk(30, 1, 32, true), "peaceful-zone targets are off limits");
		check("victim-ok", com.livingworlds.botai.mind.PkPlan.victimOk(30, 1, 32, false), "a same-tier single is a legal victim");
		check("victim-weak-party", com.livingworlds.botai.mind.PkPlan.victimOk(30, 2, 30, false), "a weaker/equal party is legal");

		System.out.println(_failures == 0 ? "PkHuntTest OK (0 failures)" : "PkHuntTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
