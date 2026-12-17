/**
 * Wi 4.5 red harness: mass battle planning core (§12.5, §9.8 A5). Game-free:
 * call gates, rally choice by presence, start condition, assembly timing.
 */
public class MassBattleTest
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
		final var M = com.livingworlds.botai.director.MassPlan.class;
		final long NOW = 1_000_000L;

		// shouldCall: war + headcount + cooldown
		check("war-required", !com.livingworlds.botai.director.MassPlan.shouldCall(false, 3, 3, NOW, java.util.Map.of(), 1L, 2L), "no war means no mass battle");
		check("headcount-required", !com.livingworlds.botai.director.MassPlan.shouldCall(true, 1, 3, NOW, java.util.Map.of(), 1L, 2L), "attacker below min parties must not call");
		check("call-ok", com.livingworlds.botai.director.MassPlan.shouldCall(true, 2, 2, NOW, java.util.Map.of(), 1L, 2L), "war + 2v2 must call");
		final java.util.Map<Long, Long> lastByPair = new java.util.HashMap<>();
		lastByPair.put(com.livingworlds.botai.director.MassPlan.pairKey(1L, 2L), NOW - 1000L);
		check("cooldown-holds", !com.livingworlds.botai.director.MassPlan.shouldCall(true, 3, 3, NOW, lastByPair, 1L, 2L), "pair cooldown must hold");
		lastByPair.put(com.livingworlds.botai.director.MassPlan.pairKey(1L, 2L), NOW - com.livingworlds.botai.config.BotAiConfig.MASS_BATTLE_COOLDOWN_MIN * 60_000L - 1);
		check("cooldown-free", com.livingworlds.botai.director.MassPlan.shouldCall(true, 3, 3, NOW, lastByPair, 1L, 2L), "pair may refight after cooldown");

		// rally choice: anchor with max combined presence of the two clans
		final java.util.Map<String, int[]> presence = new java.util.HashMap<>();
		presence.put("valley-of-saints-2", new int[]
		{
			3, 1
		});
		presence.put("imperial-tomb-1", new int[]
		{
			1, 3
		});
		presence.put("hot-springs-3", new int[]
		{
			2, 2
		});
		final var rally = com.livingworlds.botai.director.MassPlan.pickRally(presence, java.util.Set.of("valley-of-saints-2", "imperial-tomb-1", "hot-springs-3"));
		check("rally-max-front", "hot-springs-3".equals(rally), "the 2+2 intersection anchor must be the front, got " + rally);
		check("rally-empty", com.livingworlds.botai.director.MassPlan.pickRally(java.util.Map.of(), java.util.Set.of()) == null, "no presence means no front");

		// start condition: both sides assembled inside the radius
		check("start-ready", com.livingworlds.botai.director.MassPlan.battleStart(2, 2, java.util.List.of(900, 1100), java.util.List.of(1000, 800)), "2v2 assembled inside radius must start");
		check("start-one-side", !com.livingworlds.botai.director.MassPlan.battleStart(2, 2, java.util.List.of(900, 1100), java.util.List.of(2500, 9000)), "a side outside the radius blocks the start");
		check("start-count", !com.livingworlds.botai.director.MassPlan.battleStart(2, 2, java.util.List.of(1500), java.util.List.of(1900, 1200)), "below min assembled parties blocks the start");

		// assembly time norm: <= 15 min (KPI §14.1)
		check("assembly-norm-ok", com.livingworlds.botai.director.MassPlan.assemblyTimeOk(NOW - (15 * 60_000L - 1000), NOW), "14:59 assembly is within the norm");
		check("assembly-norm-breach", !com.livingworlds.botai.director.MassPlan.assemblyTimeOk(NOW - (15 * 60_000L + 1000), NOW), "15:01 assembly breaches the norm");

		// winner by losses
		check("winner-fewer-losses", com.livingworlds.botai.director.MassPlan.winner(3, 7) == 1, "side 1 with fewer losses wins");
		check("winner-tie-null", com.livingworlds.botai.director.MassPlan.winner(5, 5) == 0, "a tie has no winner");

		System.out.println(_failures == 0 ? "MassBattleTest OK (0 failures)" : "MassBattleTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
