/**
 * Wi 2.5 red harness: spontaneous ambush rolls (§9.7). Pure function, seeded
 * deterministically per (partyKey, window).
 */
public class AmbushRollTest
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
		final var A = com.livingworlds.botai.mind.AmbushRoll.class;
		final double TH = com.livingworlds.botai.config.BotAiConfig.AMBUSH_AGGRESSION_THRESHOLD;

		// zero aggression party never ambushes at the stock 0.70 threshold
		int zeroAggro = 0;
		for (int w = 0; w < 50; w++)
		{
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(0.0, 0, 0.5, 0, 20, 25, 1, w))
			{
				zeroAggro++;
			}
		}
		check("pacifists-never", zeroAggro == 0, "aggression 0 must never trigger at threshold " + TH);

		// max aggression + full advantage + grudge: almost always
		int berserk = 0;
		for (int w = 0; w < 50; w++)
		{
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(1.0, 3, 1.0, 5, 30, 32, 1, w))
			{
				berserk++;
			}
		}
		check("berserk-usually", berserk >= 45, "max stats must trigger in >=45/50 windows, got " + berserk);

		// tier gap beyond ±1: never
		int farTier = 0;
		for (int w = 0; w < 50; w++)
		{
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(1.0, 3, 1.0, 5, 20, 70, 1, w))
			{
				farTier++;
			}
		}
		check("tier-gap-never", farTier == 0, "parties 3 tiers apart must never skirmish");

		// below min level: never
		check("min-level", !com.livingworlds.botai.mind.AmbushRoll.triggers(1.0, 3, 1.0, 5, 15, 22, 1, 0), "level 15 party must not ambush");

		// grudge lowers the bar: aggression 0.5, no advantage, no grudge -> rare
		int plain = 0;
		int grudge = 0;
		for (int w = 0; w < 50; w++)
		{
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(0.5, 0, 0.5, 0, 40, 42, 1, w))
			{
				plain++;
			}
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(0.5, 0, 0.5, 4, 40, 42, 1, w))
			{
				grudge++;
			}
		}
		check("grudge-lowers-bar", grudge > plain, "fresh grudge must increase trigger rate (" + grudge + " vs " + plain + ")");

		// cooldown: same party within the window must not re-roll true after a trigger
		int triggered = -1;
		for (int w = 0; w < 200; w++)
		{
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(1.0, 3, 1.0, 5, 30, 32, 1, w))
			{
				triggered = w;
				break;
			}
		}
		check("cooldown-after-trigger", com.livingworlds.botai.mind.AmbushRoll.cooldownActive(triggered, triggered + 1) && !com.livingworlds.botai.mind.AmbushRoll.cooldownActive(triggered, triggered + com.livingworlds.botai.config.BotAiConfig.AMBUSH_COOLDOWN_MIN + 1), "cooldown window must hold then expire");

		System.out.println(_failures == 0 ? "AmbushRollTest OK (0 failures)" : "AmbushRollTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
