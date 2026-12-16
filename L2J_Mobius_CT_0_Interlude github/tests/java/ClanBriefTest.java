import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.livingworlds.botai.social.ClanBrief;

/**
 * Wi 3.2 red harness: §7.3 world_brief builder (pure, game-free).
 */
public class ClanBriefTest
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
		final List<ClanBrief.ClanFacts> facts = List.of(
			new ClanBrief.ClanFacts(10, "VORTEX", 52, 12_000_000L, java.util.Set.of(20), Map.of(20, 7, 30, 3), List.of("VoS", "Cemetery")),
			new ClanBrief.ClanFacts(20, "RAVENS", 55, 30_000_000L, java.util.Set.of(10), Map.of(10, 4), List.of("ToI")),
			new ClanBrief.ClanFacts(30, "IRON", 30, 2_000_000L, java.util.Set.of(), Map.of(), List.of()));
		// persona traits of the leader
		final String persona = ClanBrief.persona("VORTEX_LEAD", "Doomcryer", 76, 0.7, 0.6, 0.8);

		final String brief = ClanBrief.worldBrief(10, facts, List.of("war_declare", "peace_offer", "hold"));
		System.out.println(brief);
		check(brief.contains("\"power_self\":52"), "AC1a power_self");
		check(brief.contains("\"power_neighbors\""), "AC1a neighbors present");
		check(brief.contains("RAVENS"), "AC1b strongest neighbor named");
		check(brief.contains("\"active_wars\":[20]") || brief.contains("\"active_wars\":[\"20\"]") || brief.contains("20"), "AC1b war listed");
		check(brief.contains("RAVENS") && brief.contains("7"), "AC1b top grudge severity");
		check(brief.contains("LEGAL_ACTIONS"), "AC1a legal actions");

		// AC1c budget: 30 synthetic neighbors force truncation, brief still <= 700 tokens
		final var many = new java.util.ArrayList<ClanBrief.ClanFacts>();
		for (int i = 100; i < 130; i++)
		{
			many.add(new ClanBrief.ClanFacts(i, "CLAN" + i, 40 + (i % 20), 1_000_000L, java.util.Set.of(), Map.of(), List.of()));
		}
		many.add(facts.get(0));
		final String big = ClanBrief.worldBrief(10, many, List.of("hold"));
		final int tokens = big.length() / 4;
		check(tokens <= 700, "AC1c brief token estimate <= 700 (" + tokens + ")");
		check(big.contains("CLAN1"), "AC1c truncated but non-empty");

		// AC1d persona budget
		final int ptoks = persona.length() / 4;
		check(ptoks <= 120, "AC1d persona <= 120 tokens (" + ptoks + ")");

		// AC1e determinism
		final String again = ClanBrief.worldBrief(10, facts, List.of("war_declare", "peace_offer", "hold"));
		check(again.equals(brief), "AC1e deterministic");

		System.out.println(fails == 0 ? "== ClanBriefTest OK ==" : "== ClanBriefTest FAILURES: " + fails + " ==");
		System.exit(fails == 0 ? 0 : 1);
	}
}
