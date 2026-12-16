package com.livingworlds.botai.llm;

/**
 * Wi 3.1: outcome of one gateway call. cached/degraded never both true.
 * A degraded reply carries empty content — callers apply fallback policy (§7.5).
 */
public record LlmReply(String content, int tokensPrompt, int tokensCompletion, boolean cached, boolean degraded)
{
	public static LlmReply degradedReply()
	{
		return new LlmReply("", 0, 0, false, true);
	}
}
