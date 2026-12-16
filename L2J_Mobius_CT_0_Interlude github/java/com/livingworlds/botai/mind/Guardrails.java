package com.livingworlds.botai.mind;

import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.social.ClanBrief;

/**
 * Wi 3.3: deterministic veto layer (§7.4). Order: whitelist → preconditions →
 * confidence. Idempotency lives in the executor (Wi 3.4): a repeat of the
 * active state is a no-op there, not a guardrail rejection here.
 */
public final class Guardrails
{
	/** verdict of one review round */
	public record Verdict(boolean applied, boolean fallback, String reason)
	{
		public static Verdict ok()
		{
			return new Verdict(true, false, null);
		}

		public static Verdict reject(String reason)
		{
			return new Verdict(false, false, reason);
		}

		public static Verdict fallback(String reason)
		{
			return new Verdict(false, true, reason);
		}
	}

	public Verdict review(ClanBrief.ClanFacts self, CouncilDecision d, int targetClanId, int members, int clanLevel)
	{
		if ((d == null) || !d.onMenu())
		{
			return Verdict.reject("action off menu");
		}
		if (d.confidence() < 0.5)
		{
			return Verdict.fallback("confidence " + d.confidence() + " < 0.5");
		}
		if ("war_declare".equals(d.action()))
		{
			if (members < BotAiConfig.MIN_WAR_MEMBERS)
			{
				return Verdict.reject("members " + members + " < " + BotAiConfig.MIN_WAR_MEMBERS);
			}
			if (clanLevel < 3)
			{
				return Verdict.reject("clan level " + clanLevel + " < 3");
			}
			if (self.warWith().contains(targetClanId))
			{
				return Verdict.reject("already at war with " + d.target());
			}
			if (self.treasury() < BotAiConfig.WAR_RESERVE)
			{
				return Verdict.reject("treasury below warReserve");
			}
		}
		if ("budget_alloc".equals(d.action()) && (self.treasury() < BotAiConfig.WAR_RESERVE))
		{
			return Verdict.reject("budget over treasury");
		}
		return Verdict.ok();
	}
}
