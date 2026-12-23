/*
 * M49/BOT-2026-056 acceptance harness: the Wi 2.9c fight-fatigue watchdog
 * must be hp-aware — press the wounded instead of stalemate-disengaging
 * exactly when a same-level victim is about to die (the 2026-12-23 drought:
 * 2006 stalemates, 0 PvP kills in 6h, SUM(pvpkills) frozen).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 */
public class FightFatigueTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	public static void main(String[] args)
	{
		final long max = com.livingworlds.botai.config.BotAiConfig.FIGHT_MAX_MS;
		final long pressMax = com.livingworlds.botai.config.BotAiConfig.FIGHT_PRESS_MAX_MS;
		final double pressTarget = com.livingworlds.botai.config.BotAiConfig.PRESS_TARGET_HP;
		final double pressSelf = com.livingworlds.botai.config.BotAiConfig.PRESS_SELF_HP;

		// Wi 2.9c baseline: healthy target beyond the cap -> fatigue disengage.
		check("calm-holds", !com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max, 1.0, 1.0), "fight inside the cap always holds");
		check("calm-fatigue", com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, 1.0, 1.0), "healthy target fatigues past the cap");
		check("wounded-holds", !com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, 0.30, 0.80), "wounded target (30% hp, self 80%) gets pressed, not fatigued");
		check("wounded-press-end", com.livingworlds.botai.layers.FightFatigue.shouldDisengage(pressMax + 1, 0.30, 0.80), "press window ends at FIGHT_PRESS_MAX_MS");
		check("wounded-at-threshold", com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, pressTarget, 0.80), "target at exactly the threshold fatigues (strict <)");
		check("self-low-no-press", com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, 0.30, 0.40), "wounded SELF below " + pressSelf + " still fatigues — no suicide press");
		check("self-at-threshold-safe", com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, 0.30, pressSelf), "self at exactly the threshold fatigues (strict >, boundary is the safe side, §12.3 style)");
		check("target-recovered", com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, 0.60, 0.80), "target healed past the threshold fatigues again");
		check("press-max-inside", !com.livingworlds.botai.layers.FightFatigue.shouldDisengage(pressMax, 0.10, 1.0), "press window inclusive at its own cap");
		check("lethal-window-holds", !com.livingworlds.botai.layers.FightFatigue.shouldDisengage(max + 1, 0.0, 0.80), "target at ~0 hp is the lethal window — the press must hold (isDead upstream handles corpses)");

		// knob sanity: the press window is strictly wider than the fatigue cap.
		check("window-wider", pressMax > max, "FIGHT_PRESS_MAX_MS must exceed FIGHT_MAX_MS");
		check("thresholds-sane", (pressTarget > 0.0) && (pressTarget < 1.0) && (pressSelf > 0.0) && (pressSelf < 1.0), "press thresholds are hp fractions");

		if (_failures > 0)
		{
			System.out.println("FightFatigueTest: " + _failures + " FAILURES");
			System.exit(1);
		}
		System.out.println("FightFatigueTest: OK");
	}
}
