package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.function.Supplier;

/**
 * Wi 3.2: council_decision audit (§7.4.6 — every attempt logged, including
 * REJECTED with a reason and FALLBACK). Best-effort like LlmCallDao.
 */
public class CouncilDecisionDao
{
	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(CouncilDecisionDao.class.getName());
	private final Supplier<Connection> _db;

	public CouncilDecisionDao(Supplier<Connection> db)
	{
		_db = db;
	}

	public void log(int clanId, String decisionPoint, String action, String paramsJson, Double confidence, String rationale, String verdict, String rejectReason)
	{
		try (Connection c = _db.get();
			PreparedStatement ps = c.prepareStatement("INSERT INTO council_decision (clan_id, decision_point, action, params_json, confidence, rationale, verdict, reject_reason) VALUES (?,?,?,?,?,?,?,?)"))
		{
			ps.setInt(1, clanId);
			ps.setString(2, decisionPoint);
			ps.setString(3, action);
			ps.setString(4, paramsJson);
			if (confidence == null)
			{
				ps.setNull(5, java.sql.Types.FLOAT);
			}
			else
			{
				ps.setFloat(5, confidence.floatValue());
			}
			ps.setString(6, rationale);
			ps.setString(7, verdict);
			ps.setString(8, rejectReason);
			ps.executeUpdate();
		}
		catch (Throwable t)
		{
			// audit stays best-effort, but a silent drop hides a lost decision
			// (4 provider answers on 23 Dec left no council_decision rows)
			if (LOGGER.isLoggable(java.util.logging.Level.WARNING))
			{
				LOGGER.warning("BotAi council audit insert failed: " + t);
			}
		}
	}
}
