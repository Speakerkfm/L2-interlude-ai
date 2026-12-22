/**
 * R3 harness: the boss-march watchdog (mind/HuntMarch), extracted from
 * driveGoal. Cases: M25 progress/orbit, M10 stall strikes, the compound GK
 * verdict with its 60s cooldown, M21/M22a full-leg cadence, M14 epic-anchor
 * approach pick. Convention: standalone main(), exit 0 = pass.
 */
public class HuntMarchTest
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
		final long NOW = 1_000_000L;

		// --- cadence + M25 progress ------------------------------------------
		final com.livingworlds.botai.mind.HuntMarch m = new com.livingworlds.botai.mind.HuntMarch();
		m.watchdog(NOW, 4000, true, 0, 0); // first sample
		check("watchdog-cadence", !m.watchdogDue(NOW + 1000L) && m.watchdogDue(NOW + 3000L), "the watchdog runs on a 3s cadence");
		m.watchdog(NOW + 3000L, 3800, true, 200, 0); // improving (<150/3s reads as stalled - positions must really move)
		check("orbit-not-triggered-while-improving", m.watchdog(NOW + 6000L, 3700, true, 400, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.WALK_ON, "a shrinking radius is progress, not an orbit (M25)");
		// M25: radius never shrinks for >30s beyond attack range -> stale
		check("orbit-stale-triggers-gk", m.watchdog(NOW + 40_000L, 3700, true, 600, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.GK_JUMP, "30s without a better distance is an orbit (M25: Lyrdoth, 12 min at 1544)");

		// --- M10 stall strikes --------------------------------------------------
		final com.livingworlds.botai.mind.HuntMarch s = new com.livingworlds.botai.mind.HuntMarch();
		s.watchdog(NOW, 8000, true, 0, 0);
		check("one-strike-not-enough", s.watchdog(NOW + 3000L, 8000, true, 0, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.WALK_ON, "the first no-move strike only watches (M10)");
		check("two-strikes-jump", s.watchdog(NOW + 6000L, 8000, true, 50, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.GK_JUMP, "two no-move strikes GK-jump (M10: 8 min standing at 79k)");
		check("movement-clears-strikes", s.watchdogDue(NOW + 9_000L) && s.watchdog(NOW + 9_000L, 7000, true, 5000, 5000) == com.livingworlds.botai.mind.HuntMarch.Verdict.WALK_ON && s.watchdog(NOW + 12_000L, 7000, true, 5050, 5050) == com.livingworlds.botai.mind.HuntMarch.Verdict.WALK_ON, "moving between checks keeps the march alive");

		// --- GK cooldown ----------------------------------------------------------
		final com.livingworlds.botai.mind.HuntMarch c = new com.livingworlds.botai.mind.HuntMarch();
		check("no-path-far-jumps", c.watchdog(NOW, 20_000, false, 0, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.GK_JUMP, "no foot path beyond the A*-lie zone (10k) jumps on the very first watchdog tick (M21)");
		check("gk-cooldown-holds", c.watchdog(NOW + 3000L, 19_000, false, 200, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.WALK_ON, "within 60s of a jump the verdict waits");
		check("gk-cooldown-expires", c.watchdog(NOW + 65_000L, 19_000, false, 400, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.GK_JUMP, "after the cooldown the same facts jump");
		check("no-path-near-walks", new com.livingworlds.botai.mind.HuntMarch().watchdog(NOW + 100_000L, 8000, false, 0, 0) == com.livingworlds.botai.mind.HuntMarch.Verdict.WALK_ON, "inside the last-10k zone only progress/strikes decide, not pathability (M21 tunnels)");

		// --- M21/M22a full-leg cadence ---------------------------------------------
		final com.livingworlds.botai.mind.HuntMarch f = new com.livingworlds.botai.mind.HuntMarch();
		check("full-leg-first", f.fullLegDue(NOW, 100, 200, 300, true), "the first full leg is always issued");
		check("full-leg-same-leg-moving", !f.fullLegDue(NOW + 1000L, 120, 220, 300, true), "a moving bot keeps its A* leg (M22a: no A* restart)");
		check("full-leg-standing-10s", f.fullLegDue(NOW + 11_000L, 100, 200, 300, false), "a standing bot re-issues after 10s (Belras, 241s at 0 u/s)");
		final com.livingworlds.botai.mind.HuntMarch f2 = new com.livingworlds.botai.mind.HuntMarch();
		f2.fullLegDue(NOW, 100, 200, 300, true);
		check("full-leg-boss-moved", f2.fullLegDue(NOW + 1000L, 900, 900, 300, true), "a boss moving >=500 units re-issues the leg (live-coordinate refresh)");

		// --- M14 epic approach anchor ------------------------------------------------
		final java.util.List<com.livingworlds.botai.mind.Anchor> anchors = java.util.List.of(new com.livingworlds.botai.mind.Anchor("tower-a", 10, 40, 0, 1000, 1000, 0), new com.livingworlds.botai.mind.Anchor("tower-b", 10, 40, 0, 5000, 5000, 0));
		check("nearest-anchor", com.livingworlds.botai.mind.HuntMarch.nearestAnchor(anchors, 1100, 1100).name().equals("tower-a"), "the epic approach lands via the nearest farm anchor");
		check("nearest-anchor-empty", com.livingworlds.botai.mind.HuntMarch.nearestAnchor(java.util.List.of(), 0, 0) == null, "no anchors -> no approach hop, land on the boss");

		System.out.println(_failures == 0 ? "HuntMarchTest OK (0 failures)" : "HuntMarchTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
