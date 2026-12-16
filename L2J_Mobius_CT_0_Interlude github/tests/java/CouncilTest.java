import java.util.List;
import java.util.Map;
import java.util.Set;

import com.livingworlds.botai.mind.CouncilDecision;
import com.livingworlds.botai.mind.Guardrails;
import com.livingworlds.botai.social.CouncilLedger;
import com.livingworlds.botai.social.FallbackPolicy;

/**
 * Wi 3.3 red harness: parse, guardrails, fallback, ledger (pure, game-free).
 */
public class CouncilTest
{
	static int fails = 0;

	static void check(boolean ok, String what)
	{
		if (ok)
		{
			System.out.println("PASS " + what);
		}
		else
		{
			fails++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args)
	{
		// ---- AC1 parse ----
		final CouncilDecision d1 = CouncilDecision.parse("{\"action\":\"war_declare\",\"params\":{\"target\":\"RAVENS\"},\"confidence\":0.82,\"rationale\":\"обиды\"}");
		check(d1 != null && "war_declare".equals(d1.action()) && d1.confidence() == 0.82 && "RAVENS".equals(d1.target()), "AC1 parse plain");
		final CouncilDecision d2 = CouncilDecision.parse("```json\n{\"action\":\"hold\",\"confidence\":0.9}\n```");
		check(d2 != null && "hold".equals(d2.action()), "AC1 parse fenced");
		final CouncilDecision d3 = CouncilDecision.parse("мусор без json");
		check(d3 == null, "AC1 parse garbage -> null");

		// ---- AC1 guardrails ----
		final Guardrails g = new Guardrails();
		final var facts = new com.livingworlds.botai.social.ClanBrief.ClanFacts(10, "VORTEX", 52, 5_000_000L, Set.of(30), Map.of(20, 7), List.of());
		final var strong = new com.livingworlds.botai.social.ClanBrief.ClanFacts(10, "VORTEX", 52, 5_000_000L, Set.of(), Map.of(20, 7), List.of());
		check(g.review(strong, war("IRON", 0.9), 20, 15, 3).applied(), "AC1 war_declare applied when preconditions hold");
		final var atWar = new com.livingworlds.botai.social.ClanBrief.ClanFacts(10, "VORTEX", 52, 5_000_000L, Set.of(20), Map.of(20, 7), List.of());
		check(!g.review(atWar, war("RAVENS", 0.9), 20, 15, 3).applied(), "AC1 reject: already at war with target (warWith contains 20)");
		check(!g.review(strong, war("IRON", 0.9), 20, 14, 3).applied(), "AC1 reject: members 14 < 15");
		check(!g.review(strong, war("IRON", 0.9), 20, 15, 2).applied(), "AC1 reject: clan level 2 < 3");
		check(!g.review(strong, war("IRON", 0.4), 20, 15, 3).applied(), "AC1 fallback: confidence 0.4 < 0.5");
		final var poor = new com.livingworlds.botai.social.ClanBrief.ClanFacts(10, "VORTEX", 52, 50_000L, Set.of(), Map.of(20, 7), List.of());
		check(!g.review(poor, war("IRON", 0.9), 20, 15, 3).applied(), "AC1 reject: treasury < warReserve");
		check(!g.review(strong, CouncilDecision.parse("{\"action\":\"nuke_server\",\"confidence\":0.9}"), 20, 15, 3).applied(), "AC1 reject: off-menu action");

		// ---- AC1 fallback policy ----
		final var grudging = new com.livingworlds.botai.social.ClanBrief.ClanFacts(10, "VORTEX", 52, 5_000_000L, Set.of(), Map.of(20, 55, 30, 3), List.of());
		final var warring = new com.livingworlds.botai.social.ClanBrief.ClanFacts(10, "VORTEX", 52, 5_000_000L, Set.of(20), Map.of(20, 55), List.of());
		check("revenge_focus".equals(FallbackPolicy.decide(grudging, 0).action()) && "20".equals(FallbackPolicy.decide(grudging, 0).target()), "AC1 fallback: revenge top offender");
		check("peace_offer".equals(FallbackPolicy.decide(warring, 1_000_000).action()), "AC1 fallback: attrition -> peace");
		check("hold".equals(FallbackPolicy.decide(strong, 0).action()), "AC1 fallback: nothing -> hold");
		check("recruit_accept".equals(FallbackPolicy.decide(strong, 0, 10).action()), "AC1 fallback: undermanned -> recruit");

		// ---- AC1 ledger ----
		final long[] clockNow = { 0L };
		final CouncilLedger ledger = new CouncilLedger(() -> clockNow[0]);
		for (int i = 0; i < 8; i++)
		{
			clockNow[0] += 125 * 60_000L; // past the 2h point cooldown, all inside one UTC day
			check(ledger.mayCall(10, "WAR_REVIEW"), "AC1 ledger call " + (i + 1) + " allowed");
			ledger.record(10, "WAR_REVIEW", true);
		}
		clockNow[0] += 125 * 60_000L;
		check(!ledger.mayCall(10, "WAR_REVIEW"), "AC1 ledger daily cap 8");
		final CouncilLedger cd = new CouncilLedger(() -> 0L);
		cd.record(20, "WAR_REVIEW", true);
		check(!cd.mayCall(20, "WAR_REVIEW"), "AC1 ledger point cooldown blocks");
		final CouncilLedger late = new CouncilLedger(() -> 3 * 3600_000L);
		late.record(20, "WAR_REVIEW", true);
		late.clock(() -> 3 * 3600_000L + 121 * 60_000L);
		check(late.mayCall(20, "WAR_REVIEW"), "AC1 ledger cooldown expiry (2h+1m)");
		final CouncilLedger streak = new CouncilLedger(() -> 0L);
		streak.record(30, "WAR_REVIEW", false);
		streak.record(30, "WAR_REVIEW", false);
		check(streak.forcedFallback(30), "AC1 ledger 2-fail streak -> forced fallback");

		System.out.println(fails == 0 ? "== CouncilTest OK ==" : "== CouncilTest FAILURES: " + fails + " ==");
		System.exit(fails == 0 ? 0 : 1);
	}

	static CouncilDecision war(String target, double conf)
	{
		return CouncilDecision.parse("{\"action\":\"war_declare\",\"params\":{\"target\":\"" + target + "\"},\"confidence\":" + conf + "}");
	}
}
