package com.livingworlds.botai.llm;

/**
 * Wi 3.1: one council-style call (§7.3). The prompt is three budgeted blocks;
 * the gateway composes the wire format. purpose feeds llm_call_log only.
 */
public record LlmRequest(String purpose, String system, String persona, String brief, int maxTokens)
{
	public LlmRequest
	{
		purpose = purpose == null ? "?" : purpose;
		system = system == null ? "" : system;
		persona = persona == null ? "" : persona;
		brief = brief == null ? "" : brief;
		maxTokens = Math.max(16, maxTokens);
	}
}
