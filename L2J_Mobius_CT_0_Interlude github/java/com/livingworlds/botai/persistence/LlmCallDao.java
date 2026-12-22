package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.util.function.Supplier;

/**
 * Wi 3.1: llm_call_log writer (§7.6). A logging failure never surfaces:
 * the call already succeeded, its audit row is best-effort.
 */
public class LlmCallDao
{
	private final Supplier<Connection> _db;

	public LlmCallDao(Supplier<Connection> db)
	{
		_db = db;
	}

	public void log(String purpose, String model, int tokensPrompt, int tokensCompletion, boolean cacheHit, boolean degraded, boolean ok, String decision)
	{
		log(purpose, model, tokensPrompt, tokensCompletion, cacheHit, degraded, ok, decision, 0);
	}

	/** M39: with the measured network latency for the l2admin gauge. */
	public void log(String purpose, String model, int tokensPrompt, int tokensCompletion, boolean cacheHit, boolean degraded, boolean ok, String decision, int durationMs)
	{
		try (Connection c = _db.get();
			PreparedStatement ps = c.prepareStatement("INSERT INTO llm_call_log (ts, purpose, model, tokens_prompt, tokens_completion, cache_hit, degraded, ok, decision, duration_ms) VALUES (NOW(),?,?,?,?,?,?,?,?,?)"))
		{
			ps.setString(1, purpose);
			ps.setString(2, model);
			ps.setInt(3, tokensPrompt);
			ps.setInt(4, tokensCompletion);
			ps.setInt(5, cacheHit ? 1 : 0);
			ps.setInt(6, degraded ? 1 : 0);
			ps.setInt(7, ok ? 1 : 0);
			ps.setString(8, decision == null ? null : decision.substring(0, Math.min(255, decision.length())));
			ps.setInt(9, durationMs);
			ps.executeUpdate();
		}
		catch (Throwable ignored)
		{
			// audit is best-effort by design (§7.6)
		}
	}
}
