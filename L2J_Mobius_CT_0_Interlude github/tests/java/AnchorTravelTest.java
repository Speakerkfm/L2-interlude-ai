/**
 * R3 harness: the anchor-travel safety state machine (mind/AnchorTravel),
 * extracted from driveGoal. Cases: Wi 2.9 stall strikes, M12 at-anchor guard,
 * combat reset, D5 repick window, M30 stuck storm, Wi 5.6 s2 escape credit.
 * Convention: standalone main(), exit 0 = pass.
 */
public class AnchorTravelTest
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
		final com.livingworlds.botai.mind.AnchorTravel.Stuck NONE = com.livingworlds.botai.mind.AnchorTravel.Stuck.NONE;
		final com.livingworlds.botai.mind.AnchorTravel.Stuck STRIKE = com.livingworlds.botai.mind.AnchorTravel.Stuck.STRIKE;
		final com.livingworlds.botai.mind.AnchorTravel.Escape WAIT = com.livingworlds.botai.mind.AnchorTravel.Escape.WAIT;
		final com.livingworlds.botai.mind.AnchorTravel.Escape CREDIT = com.livingworlds.botai.mind.AnchorTravel.Escape.CREDIT;
		final com.livingworlds.botai.mind.AnchorTravel.Escape EXPIRE = com.livingworlds.botai.mind.AnchorTravel.Escape.EXPIRE;

		// --- Wi 2.9 stall strikes + M12 guard -----------------------------------
		final com.livingworlds.botai.mind.AnchorTravel t = new com.livingworlds.botai.mind.AnchorTravel();
		t.check(NOW, 0, 0, false, 5000); // first sample
		check("check-cadence", !t.checkDue(NOW + 1000L) && t.checkDue(NOW + 3000L), "the travel check runs on a 3s cadence");
		check("first-strike-watches", t.check(NOW + 3000L, 0, 0, false, 5000) == NONE, "the first mid-journey no-move strike only watches");
		check("second-strike-fires", t.check(NOW + 6000L, 30, 30, false, 5000) == STRIKE, "two strikes hand the bot to the rescue (Wi 2.9)");
		t.clear();
		check("m12-at-anchor-idle", t.check(NOW + 9000L, 0, 0, false, 5000) == NONE && t.check(NOW + 12_000L, 0, 0, false, 900) == NONE, "a standstill within 1000 of the anchor is a farm pause, not a wedge (M12: 46 fails/10min)");
		final com.livingworlds.botai.mind.AnchorTravel t2 = new com.livingworlds.botai.mind.AnchorTravel();
		t2.check(NOW, 0, 0, false, 5000);
		t2.check(NOW + 3000L, 0, 0, false, 5000);
		check("combat-resets", t2.check(NOW + 6000L, 0, 0, true, 5000) == NONE && t2.check(NOW + 7000L, 0, 0, false, 5000) == NONE, "combat clears the strikes (4h run benched all 79 anchors) and rearms the cadence");
		final com.livingworlds.botai.mind.AnchorTravel t3 = new com.livingworlds.botai.mind.AnchorTravel();
		t3.check(NOW, 0, 0, false, 5000);
		t3.check(NOW + 3000L, 0, 0, false, 5000);
		check("movement-resets", t3.check(NOW + 6000L, 400, 400, false, 5000) == NONE, "real movement between checks clears the strikes");

		// --- D5 repick window ------------------------------------------------------
		final com.livingworlds.botai.mind.AnchorTravel d = new com.livingworlds.botai.mind.AnchorTravel();
		check("repick-fresh-allows", d.repickAllowed(NOW), "fresh state allows a repick");
		d.noteRepick(NOW);
		check("repick-window-holds", !d.repickAllowed(NOW + 4_000L), "inside 5s the rescue handler waits (104 re-fires/min)");
		check("repick-window-expires", d.repickAllowed(NOW + 5_000L), "after 5s a new repick is allowed");

		// --- M30 stuck storm ---------------------------------------------------------
		final com.livingworlds.botai.mind.AnchorTravel st = new com.livingworlds.botai.mind.AnchorTravel();
		check("storm-first-watches", !st.stormArrival(NOW), "the first stuck-repick only counts");
		check("storm-second-watches", !st.stormArrival(NOW + 60_000L), "the second counts too");
		check("storm-third-arrives", st.stormArrival(NOW + 120_000L), "the third within 10 minutes arrives directly (M30: the ladder feeds on itself)");
		check("storm-resets-after-arrival", !st.stormArrival(NOW + 180_000L), "the storm bookkeeping resets after the arrival");
		final com.livingworlds.botai.mind.AnchorTravel slow = new com.livingworlds.botai.mind.AnchorTravel();
		slow.stormArrival(NOW);
		slow.stormArrival(NOW + 660_000L); // 11 minutes later: window expired, count restarts
		check("storm-window-expires", !slow.stormArrival(NOW + 720_000L), "repicks 11 minutes apart never storm");

		// --- Wi 5.6 s2 escape credit ---------------------------------------------------
		final com.livingworlds.botai.mind.AnchorTravel e = new com.livingworlds.botai.mind.AnchorTravel();
		check("escape-nothing-pending", e.escapeCheck(NOW, 0, 0) == WAIT && e.escapeVector() == null, "no escape attempt -> nothing to credit");
		e.noteEscape(10, 10, 256, 0, NOW, 100, 100);
		check("escape-waits-for-move", e.escapeCheck(NOW + 1000L, 150, 100) == WAIT, "still near the wedge cell -> no credit yet");
		check("escape-credits", e.escapeCheck(NOW + 2000L, 400, 100) == CREDIT && e.escapeVector() != null, ">200 units away credits the learned vector");
		e.escapeCredited();
		check("escape-consumed", e.escapeCheck(NOW + 3000L, 500, 100) == WAIT && e.escapeVector() == null, "the credit consumes the vector");
		e.noteEscape(10, 10, 256, 0, NOW + 4000L, 100, 100);
		check("escape-expires", e.escapeCheck(NOW + 4000L + 91_000L, 1000, 1000) == EXPIRE && e.escapeVector() == null, "the 90s window expires silently");

		System.out.println(_failures == 0 ? "AnchorTravelTest OK (0 failures)" : "AnchorTravelTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
