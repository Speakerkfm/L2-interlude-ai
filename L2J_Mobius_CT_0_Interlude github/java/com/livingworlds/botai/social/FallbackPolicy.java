package com.livingworlds.botai.social;

import java.util.Map;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 3.3: deterministic fallback policy (§7.5) — the world never waits for
 * a dead LLM. Precedence: attrition peace → revenge over threshold →
 * recruitment when undermanned → hold.
 */
public final class FallbackPolicy
{
	private FallbackPolicy()
	{
	}

	public static com.livingworlds.botai.mind.CouncilDecision decide(ClanBrief.ClanFacts self, long attritionLossToday)
	{
		return decide(self, attritionLossToday, BotAiConfig.MIN_WAR_MEMBERS);
	}

	public static com.livingworlds.botai.mind.CouncilDecision decide(ClanBrief.ClanFacts self, long attritionLossToday, int members)
	{
		if (!self.warWith().isEmpty() && (attritionLossToday > BotAiConfig.ATTRITION_PEACE_THRESHOLD))
		{
			// exhausted: offer peace to the current enemy
			final int enemy = self.warWith().iterator().next();
			return new com.livingworlds.botai.mind.CouncilDecision("peace_offer", String.valueOf(enemy), 0.5, "убытки за сутки выше порога — fallback");
		}
		int topClan = 0;
		int topSeverity = 0;
		for (Map.Entry<Integer, Integer> g : self.grudges().entrySet())
		{
			if (g.getValue() > topSeverity)
			{
				topSeverity = g.getValue();
				topClan = g.getKey();
			}
		}
		if (topSeverity > BotAiConfig.WAR_DECLARE_THRESHOLD)
		{
			return new com.livingworlds.botai.mind.CouncilDecision("revenge_focus", String.valueOf(topClan), 0.5, "обида выше порога — fallback");
		}
		if (members < BotAiConfig.MIN_WAR_MEMBERS)
		{
			return new com.livingworlds.botai.mind.CouncilDecision("recruit_accept", null, 0.5, "мало членов — fallback");
		}
		return new com.livingworlds.botai.mind.CouncilDecision("hold", null, 0.5, "нет оснований — fallback");
	}
}
