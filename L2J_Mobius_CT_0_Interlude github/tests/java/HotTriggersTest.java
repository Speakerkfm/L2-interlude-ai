import com.livingworlds.botai.director.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Wi 5.8 red harness: cold->hot trigger decisions (owner-picked 7 of 17).
 * Game-free, main()-convention.
 */
public class HotTriggersTest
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


	static Object field(Object o, String name)
	{
		try
		{
			final java.lang.reflect.Field fld = o.getClass().getDeclaredField(name);
			fld.setAccessible(true);
			return fld.get(o);
		}
		catch (Exception e)
		{
			throw new RuntimeException(e);
		}
	}

	static int fieldSize(Object o, String name)
	{
		return ((java.util.Map<?, ?>) field(o, name)).size();
	}
	public static void main(String[] args)
	{
		// --- facts fire their trigger, and only it ---
		HotTriggers t = new HotTriggers(10);
		HotTriggers.Facts f = new HotTriggers.Facts();
		f.warCallShortage = 2;
		f.warReserveBots = List.of("w1", "w2");
		List<HotTriggers.HotRequest> out = t.decide(f, 1_000L);
		check("WAR_RESERVE fires", out.stream().anyMatch(r -> r.reason.equals("WAR_RESERVE") && r.bot.equals("w1")));

		HotTriggers t2 = new HotTriggers(10);
		HotTriggers.Facts f2 = new HotTriggers.Facts();
		f2.raidBossId = 29001;
		f2.raidCandidates = List.of("r1", "r2");
		check("RAID_CALL fires", t2.decide(f2, 1_000L).stream().anyMatch(r -> r.reason.equals("RAID_CALL")));

		HotTriggers t3 = new HotTriggers(10);
		HotTriggers.Facts f3 = new HotTriggers.Facts();
		f3.avengeBotIds = List.of("a1", "a2");
		check("AVENGE fires", t3.decide(f3, 1_000L).stream().anyMatch(r -> r.reason.equals("AVENGE")));

		// calm facts -> nothing
		check("calm world: zero triggers", new HotTriggers(10).decide(new HotTriggers.Facts(), 1_000L).isEmpty());

		// --- budget: 15 requests, 10 slots, priority order ---
		HotTriggers tb = new HotTriggers(10);
		HotTriggers.Facts fb = new HotTriggers.Facts();
		List<String> many = new ArrayList<>();
		for (int i = 0; i < 10; i++)
		{
			many.add("w" + i);
		}
		fb.warCallShortage = 10;
		fb.warReserveBots = many;
		fb.avengeBotIds = List.of("a1", "a2", "a3");
		fb.raidCandidates = List.of("r1", "r2");
		List<HotTriggers.HotRequest> budgeted = tb.decide(fb, 1_000L);
		check("budget caps at 10", budgeted.size() == 10);
		check("priority: budget filled by WAR_RESERVE only (AVENGE/RAID starved)", budgeted.stream().allMatch(r -> r.reason.equals("WAR_RESERVE")) && budgeted.stream().noneMatch(r -> r.reason.equals("AVENGE") || r.reason.equals("RAID_CALL")));

		// --- per-bot cooldown holds the repeat ---
		List<HotTriggers.HotRequest> again = tb.decide(fb, 2_000L); // 1s later
		check("cooldown mutes the same bots", again.stream().noneMatch(r -> budgeted.stream().anyMatch(b -> b.bot.equals(r.bot))));


		// --- §10 map-growth: stale cooldown stamps prune in passing ---
		HotTriggers t10 = new HotTriggers(10);
		HotTriggers.Facts f10 = new HotTriggers.Facts();
		f10.warCallShortage = 2;
		f10.warReserveBots = List.of("w1");
		t10.decide(f10, 1_000L); // stamps w1 at t=1000
		t10.decide(f10, 1_000L + 11 * 60_000L); // re-fire re-stamps w1 at t+11min
		f10.warReserveBots = List.of();
		t10.decide(f10, 1_000L + 22 * 60_000L); // no candidates: the stale stamp prunes
		check("cooldown-stamps-pruned", fieldSize(t10, "_lastHotMs") == 0);

		System.out.println(failures == 0 ? "ALL OK" : "FAILED: " + failures);
		System.exit(failures == 0 ? 0 : 1);
	}
}
