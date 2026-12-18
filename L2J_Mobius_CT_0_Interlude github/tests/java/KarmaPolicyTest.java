/**
 * Wi 2.4 red harness: karma-awareness decision matrix (§8.6). Pure function,
 * game-free.
 */
public class KarmaPolicyTest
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
		final var P = com.livingworlds.botai.mind.KarmaPolicy.class;
		final int TH = com.livingworlds.botai.config.BotAiConfig.PK_KARMA_THRESHOLD;

		// clean bot: normal behavior everywhere
		check("clean-normal", com.livingworlds.botai.mind.KarmaPolicy.decide(0, false, false) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.NORMAL, "karma 0 must be NORMAL");
		// slightly tainted but below threshold: still normal
		check("below-threshold", com.livingworlds.botai.mind.KarmaPolicy.decide(TH - 1, false, false) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.NORMAL, "below threshold must be NORMAL");
		// at threshold: passive farming, no aggression of one's own
		check("at-threshold-passive", com.livingworlds.botai.mind.KarmaPolicy.decide(TH, false, false) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.FARM_PASSIVE, "at threshold must be FARM_PASSIVE");
		// high karma near town/guard: avoid
		check("red-avoid-town", com.livingworlds.botai.mind.KarmaPolicy.decide(TH + 3, true, false) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.AVOID_CIVILIZATION, "red near town must avoid");
		check("red-avoid-guard", com.livingworlds.botai.mind.KarmaPolicy.decide(TH + 3, false, true) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.AVOID_CIVILIZATION, "red near guard must avoid");
		// being attacked overrides passivity: self-defense is legal for everyone
		check("self-defense", com.livingworlds.botai.mind.KarmaPolicy.decide(TH + 3, false, false, true) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.NORMAL, "under attack must allow fighting");
		// 4-arg null-safety: negative karma (impossible) must not throw
		check("negative-ok", com.livingworlds.botai.mind.KarmaPolicy.decide(-5, false, false) == com.livingworlds.botai.mind.KarmaPolicy.Verdict.NORMAL, "negative karma must be NORMAL");

		System.out.println(_failures == 0 ? "KarmaPolicyTest OK (0 failures)" : "KarmaPolicyTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
