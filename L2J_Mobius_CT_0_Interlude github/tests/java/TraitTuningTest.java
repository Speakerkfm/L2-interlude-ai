/**
 * Wi 2.2 red harness: trait formulas (§6.1) — boundaries and midpoints. A
 * null profile must fall back to the BotAiConfig globals (regression safety
 * for bots without persistence).
 */
public class TraitTuningTest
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

	static com.livingworlds.botai.persistence.BotProfile profile(float ag, float lo, float gr, float di, float ri, float ch, float am)
	{
		return new com.livingworlds.botai.persistence.BotProfile(1, "t", ag, lo, gr, di, ri, ch, am, am > 0.65f);
	}

	public static void main(String[] args)
	{
		final var T = com.livingworlds.botai.mind.TraitTuning.class;

		// aggression -> retreat HP threshold: lerp(0.15, 0.55, v)
		check("aggr-0", com.livingworlds.botai.mind.TraitTuning.retreatHpPct(profile(0f, .5f, .5f, .5f, .5f, .5f, .5f)) == 0.15f, "v=0 must be 0.15");
		check("aggr-1", com.livingworlds.botai.mind.TraitTuning.retreatHpPct(profile(1f, .5f, .5f, .5f, .5f, .5f, .5f)) == 0.55f, "v=1 must be 0.55");
		check("aggr-mid", Math.abs(com.livingworlds.botai.mind.TraitTuning.retreatHpPct(profile(0.5f, .5f, .5f, .5f, .5f, .5f, .5f)) - 0.35f) < 1e-6, "v=0.5 must be 0.35");

		// risk_tolerance -> pursuit cap seconds: round(lerp(6, 16, v))
		check("risk-0", com.livingworlds.botai.mind.TraitTuning.pursuitMaxSec(profile(.5f, .5f, .5f, .5f, 0f, .5f, .5f)) == 6, "v=0 must be 6s");
		check("risk-1", com.livingworlds.botai.mind.TraitTuning.pursuitMaxSec(profile(.5f, .5f, .5f, .5f, 1f, .5f, .5f)) == 16, "v=1 must be 16s");
		check("risk-mid", com.livingworlds.botai.mind.TraitTuning.pursuitMaxSec(profile(.5f, .5f, .5f, .5f, 0.5f, .5f, .5f)) == 11, "v=0.5 must be 11s");

		// discipline -> order-follow probability: lerp(0.5, 1.0, v)
		check("disc-0", com.livingworlds.botai.mind.TraitTuning.orderProbability(profile(.5f, .5f, .5f, 0f, .5f, .5f, .5f)) == 0.5f, "v=0 must be 0.5");
		check("disc-1", com.livingworlds.botai.mind.TraitTuning.orderProbability(profile(.5f, .5f, .5f, 1f, .5f, .5f, .5f)) == 1.0f, "v=1 must be 1.0");

		// loyalty -> order response delay ms: round(lerp(1200, 200, v))
		check("loyal-0", com.livingworlds.botai.mind.TraitTuning.orderDelayMs(profile(.5f, 0f, .5f, .5f, .5f, .5f, .5f)) == 1200, "v=0 must be 1200ms");
		check("loyal-1", com.livingworlds.botai.mind.TraitTuning.orderDelayMs(profile(.5f, 1f, .5f, .5f, .5f, .5f, .5f)) == 200, "v=1 must be 200ms");

		// greed -> loot pickup radius: round(lerp(400, 1200, v))
		check("greed-0", com.livingworlds.botai.mind.TraitTuning.lootRadius(profile(.5f, .5f, 0f, .5f, .5f, .5f, .5f)) == 400, "v=0 must be 400");
		check("greed-1", com.livingworlds.botai.mind.TraitTuning.lootRadius(profile(.5f, .5f, 1f, .5f, .5f, .5f, .5f)) == 1200, "v=1 must be 1200");

		// null profile -> BotAiConfig globals
		check("null-retreat", com.livingworlds.botai.mind.TraitTuning.retreatHpPct(null) == com.livingworlds.botai.config.BotAiConfig.RETREAT_HP_PCT, "null must fall back to config");
		check("null-pursuit", com.livingworlds.botai.mind.TraitTuning.pursuitMaxSec(null) == com.livingworlds.botai.config.BotAiConfig.PURSUIT_MAX_SEC, "null must fall back to config");
		check("null-order", com.livingworlds.botai.mind.TraitTuning.orderProbability(null) == com.livingworlds.botai.config.BotAiConfig.DISCIPLINE_DEFAULT, "null must fall back to config");
		check("null-delay", com.livingworlds.botai.mind.TraitTuning.orderDelayMs(null) == 0, "null profile has no loyalty delay");

		System.out.println(_failures == 0 ? "TraitTuningTest OK (0 failures)" : "TraitTuningTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
