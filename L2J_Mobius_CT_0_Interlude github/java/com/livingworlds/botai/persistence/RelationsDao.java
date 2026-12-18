package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.function.Supplier;

/**
 * bot_relations persistence (Wi 2.1): pairwise trust, always stored with
 * bot_a &lt; bot_b so the pair has exactly one row. Trust is clamped to
 * -100..100 by the DAO — the domain lives here, not in callers.
 */
public class RelationsDao
{
	private final Supplier<Connection> _db;

	public RelationsDao(Supplier<Connection> db)
	{
		_db = db;
	}

	public void adjustTrust(int a, int b, int delta)
	{
		final int lo = Math.min(a, b);
		final int hi = Math.max(a, b);
		// UPDATE-first: the delta must stay raw for the accumulate path, and the
		// result must clamp in SQL on both paths (VALUES() cannot do both).
		// Single-writer (profile flush) — no race concern.
		final String upd = "UPDATE bot_relations SET trust = GREATEST(-100, LEAST(100, trust + ?)) WHERE bot_a=? AND bot_b=?";
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(upd))
		{
			st.setInt(1, delta);
			st.setInt(2, lo);
			st.setInt(3, hi);
			if (st.executeUpdate() > 0)
			{
				return;
			}
		}
		catch (Exception e)
		{
			throw new IllegalStateException("relations adjust failed for " + lo + "/" + hi, e);
		}
		final String ins = "INSERT INTO bot_relations (bot_a, bot_b, trust) VALUES (?,?,GREATEST(-100, LEAST(100, ?)))";
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(ins))
		{
			st.setInt(1, lo);
			st.setInt(2, hi);
			st.setInt(3, delta);
			st.executeUpdate();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("relations adjust failed for " + lo + "/" + hi, e);
		}
	}

	/** 0 when the pair has no row (strangers). */
	public int trustBetween(int a, int b)
	{
		final int lo = Math.min(a, b);
		final int hi = Math.max(a, b);
		final String sql = "SELECT trust FROM bot_relations WHERE bot_a=? AND bot_b=?";
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(sql))
		{
			st.setInt(1, lo);
			st.setInt(2, hi);
			try (ResultSet rs = st.executeQuery())
			{
				return rs.next() ? rs.getInt(1) : 0;
			}
		}
		catch (Exception e)
		{
			throw new IllegalStateException("relations select failed for " + lo + "/" + hi, e);
		}
	}

	public void delete(int botId)
	{
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement("DELETE FROM bot_relations WHERE bot_a=? OR bot_b=?"))
		{
			st.setInt(1, botId);
			st.setInt(2, botId);
			st.executeUpdate();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("relations delete failed for " + botId, e);
		}
	}
}
