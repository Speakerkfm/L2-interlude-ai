package com.livingworlds.botai.social;

import java.util.List;
import java.util.concurrent.CompletableFuture;

import com.livingworlds.botai.llm.LlmGateway;
import com.livingworlds.botai.llm.LlmReply;
import com.livingworlds.botai.llm.LlmRequest;
import com.livingworlds.botai.mind.CouncilDecision;
import com.livingworlds.botai.mind.Guardrails;
import com.livingworlds.botai.persistence.CouncilDecisionDao;

/**
 * Wi 3.3: the council pipeline — ledger gate → (forced fallback | LLM) →
 * parse → guardrails → audit. Returns the decision to EXECUTE (Wi 3.4 wires
 * execution to the engine); never throws, never blocks the caller (§5.3).
 */
public final class ClanCouncil
{
	/** §7.3 fixed system prompt (cached by the provider). */
	public static final String SYSTEM_PROMPT = "Ты — лидер клана на сервере Lineage 2 Interlude. Ты управляешь политикой клана: войны, мир, альянсы, казна. Верни ТОЛЬКО JSON вида {\"action\": \"...\", \"params\": {\"target\": \"...\"}, \"confidence\": 0..1, \"rationale\": \"...\"}. action — строго из LEGAL_ACTIONS. rationale — не длиннее двух предложений, по-русски. Никогда не предлагай действия вне списка.";

	private final LlmGateway _gateway;
	private final CouncilDecisionDao _audit;
	private final CouncilLedger _ledger;
	private final Guardrails _guardrails = new Guardrails();
	private final int _maxTokens;

	public ClanCouncil(LlmGateway gateway, CouncilDecisionDao audit, CouncilLedger ledger, int maxTokens)
	{
		_gateway = gateway;
		_audit = audit;
		_ledger = ledger;
		_maxTokens = maxTokens;
	}

	public CompletableFuture<CouncilDecision> advise(int clanId, String point, ClanBrief.ClanFacts self, List<ClanBrief.ClanFacts> all, int members, int clanLevel, int targetClanId, String persona)
	{
		if (!_ledger.mayCall(clanId, point))
		{
			return CompletableFuture.completedFuture(null); // cadence says not now
		}
		if (_ledger.forcedFallback(clanId))
		{
			_ledger.record(clanId, point, true); // the cycle is spent on fallback
			final CouncilDecision fb = FallbackPolicy.decide(self, 0, members);
			audit(clanId, point, fb, "FALLBACK", "two bad replies in a row");
			return CompletableFuture.completedFuture(fb);
		}
		final String brief = ClanBrief.worldBrief(clanId, all, List.of("war_declare", "peace_offer", "alliance_offer", "alliance_break", "revenge_focus", "spot_claim", "budget_alloc", "recruit_accept", "hold"));
		return _gateway.ask(new LlmRequest(point, SYSTEM_PROMPT, persona, brief, _maxTokens)).thenApply(reply -> resolve(clanId, point, self, reply, members, clanLevel, targetClanId));
	}

	private CouncilDecision resolve(int clanId, String point, ClanBrief.ClanFacts self, LlmReply reply, int members, int clanLevel, int targetClanId)
	{
		if (reply.degraded() || reply.cached() == false && reply.content().isEmpty())
		{
			_ledger.record(clanId, point, false);
			final CouncilDecision fb = FallbackPolicy.decide(self, 0, members);
			audit(clanId, point, fb, "FALLBACK", "llm unavailable");
			return fb;
		}
		final CouncilDecision parsed = CouncilDecision.parse(reply.content());
		if (parsed == null)
		{
			_ledger.record(clanId, point, false);
			final CouncilDecision fb = FallbackPolicy.decide(self, 0, members);
			audit(clanId, point, fb, "FALLBACK", "unparseable reply");
			return fb;
		}
		_ledger.record(clanId, point, true);
		final Guardrails.Verdict v = _guardrails.review(self, parsed, targetClanId, members, clanLevel);
		if (v.applied())
		{
			audit(clanId, point, parsed, "APPLIED", null);
			return parsed;
		}
		if (v.fallback())
		{
			final CouncilDecision fb = FallbackPolicy.decide(self, 0, members);
			audit(clanId, point, fb, "FALLBACK", v.reason());
			return fb;
		}
		audit(clanId, point, parsed, "REJECTED", v.reason());
		return null; // vetoed: no action this round
	}

	private void audit(int clanId, String point, CouncilDecision d, String verdict, String reason)
	{
		if (_audit != null)
		{
			_audit.log(clanId, point, d.action(), d.target() == null ? "{}" : "{\"target\":\"" + d.target() + "\"}", d.confidence(), d.rationale(), verdict, reason);
		}
	}
}
