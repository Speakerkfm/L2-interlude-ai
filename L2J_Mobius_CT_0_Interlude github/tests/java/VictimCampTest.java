import com.livingworlds.botai.mind.*;

/**
 * Rotating-killer anti-camp harness (game-free): N deaths at one anchor in a
 * window, regardless of WHO dealt them, must trip the migrate verdict — the
 * engine's per-killer camp guard never fires when a crowd takes turns
 * (Dûnithlin: 86 kill-credits from 86 different killers in 25 min).
 */
public class VictimCampTest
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
		final long t0 = 1_700_000_000_000L;
		final VictimCamp v = new VictimCamp(3, 30);

		check("first death no trip", !v.strike("langk-lizardman-3", t0));
		check("second death no trip", !v.strike("langk-lizardman-3", t0 + 60_000L));
		check("third same-anchor death trips", v.strike("langk-lizardman-3", t0 + 120_000L));

		final VictimCamp w = new VictimCamp(3, 30);
		check("scatter: 1st", !w.strike("wastelands-1", t0));
		check("scatter: anchor change resets", !w.strike("wastelands-5", t0 + 60_000L));
		check("scatter: back to first is 1 again", !w.strike("wastelands-1", t0 + 120_000L));

		final VictimCamp x = new VictimCamp(3, 30);
		x.strike("ruins-of-agony-2", t0);
		x.strike("ruins-of-agony-2", t0 + 60_000L);
		check("window expiry resets the streak", !x.strike("ruins-of-agony-2", t0 + 31 * 60_000L));
		check("streak rebuilds after expiry", !x.strike("ruins-of-agony-2", t0 + 32 * 60_000L));
		check("third within new window trips", x.strike("ruins-of-agony-2", t0 + 33 * 60_000L));

		final VictimCamp y = new VictimCamp(1, 30);
		check("clamp: first strike no trip", !y.strike("a", t0));
		check("clamp: second strike trips (threshold floor is 2)", y.strike("a", t0 + 1000L));

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
