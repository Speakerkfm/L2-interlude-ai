/**
 * Wi 2.6 red harness: GOAP-lite goal selection (§4.4) — utility winner and
 * re-evaluation window.
 */
public class GoapLiteTest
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
		final var G = com.livingworlds.botai.mind.GoapLite.class;

		// baseline: a healthy, wealthy, unburdened bot just farms
		check("farm-baseline", com.livingworlds.botai.mind.GoapLite.pickGoal(facts(1.0, 0, 0, 0, 100, 0)) == com.livingworlds.botai.mind.Goal.FARM_SPOT, "no needs -> FARM_SPOT");

		// gear deficit wins
		check("gear-up", com.livingworlds.botai.mind.GoapLite.pickGoal(facts(0.4, 10, 0, 0, 100, 0)) == com.livingworlds.botai.mind.Goal.GEAR_UP, "gear score 0.4 -> GEAR_UP");

		// full inventory -> TRADE
		check("trade", com.livingworlds.botai.mind.GoapLite.pickGoal(facts(1.0, 0, 96, 0, 100, 0)) == com.livingworlds.botai.mind.Goal.TRADE, "inventory 96% -> TRADE");

		// open grudge with clan revenge declared -> AVENGE
		check("avenge", com.livingworlds.botai.mind.GoapLite.pickGoal(facts(1.0, 0, 0, 5, 100, 1)) == com.livingworlds.botai.mind.Goal.AVENGE, "grudge 5 + revenge -> AVENGE");

		// ambush threshold already handled by Wi 2.5 roll; goal mirrors it
		check("ambush-goal", com.livingworlds.botai.mind.GoapLite.pickGoal(facts(1.0, 0, 0, 0, 100, 0, 0.9, 1.0)) == com.livingworlds.botai.mind.Goal.AMBUSH, "aggression 0.9 + legal target -> AMBUSH");

		// distant everything: distance penalty must not flip FARM_SPOT to others
		check("distance-no-flip", com.livingworlds.botai.mind.GoapLite.pickGoal(facts(1.0, 0, 0, 0, 100, 0, 0.0, 0.0, 9000)) == com.livingworlds.botai.mind.Goal.FARM_SPOT, "distance only penalizes, never invents needs");

		// re-evaluation window
		check("reeval-window", com.livingworlds.botai.mind.GoapLite.reevalDue(0, 29_999) == false && com.livingworlds.botai.mind.GoapLite.reevalDue(0, 30_000) == true, "30s window");

		System.out.println(_failures == 0 ? "GoapLiteTest OK (0 failures)" : "GoapLiteTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}

	static com.livingworlds.botai.mind.GoalFacts facts(double gearScore, int adenaDeficitPct, int inventoryPct, int grudgeSeverity, int hpPct, int revengeDeclared)
	{
		return facts(gearScore, adenaDeficitPct, inventoryPct, grudgeSeverity, hpPct, revengeDeclared, 0.0, 0.0, 0);
	}

	static com.livingworlds.botai.mind.GoalFacts facts(double gearScore, int adenaDeficitPct, int inventoryPct, int grudgeSeverity, int hpPct, int revengeDeclared, double partyAggression, double legalTargetNear)
	{
		return facts(gearScore, adenaDeficitPct, inventoryPct, grudgeSeverity, hpPct, revengeDeclared, partyAggression, legalTargetNear, 0);
	}

	static com.livingworlds.botai.mind.GoalFacts facts(double gearScore, int adenaDeficitPct, int inventoryPct, int grudgeSeverity, int hpPct, int revengeDeclared, double partyAggression, double legalTargetNear, int distanceToSpot)
	{
		return new com.livingworlds.botai.mind.GoalFacts(gearScore, adenaDeficitPct, inventoryPct, grudgeSeverity, hpPct, revengeDeclared, partyAggression, legalTargetNear, distanceToSpot);
	}
}
