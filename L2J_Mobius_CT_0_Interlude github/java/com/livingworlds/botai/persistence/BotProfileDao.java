package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.function.Supplier;

/**
 * bot_profile CRUD (Wi 2.1). Game-free: connections come from the injected
 * supplier (server pool in production, DriverManager in tests). One statement
 * per call — the ProfileService cache keeps this off the tick path.
 */
public class BotProfileDao
{
	private final Supplier<Connection> _db;

	public BotProfileDao(Supplier<Connection> db)
	{
		_db = db;
	}

	public void upsert(BotProfile p)
	{
		final String sql = "INSERT INTO bot_profile (bot_id, bot_name, aggression, loyalty, greed, discipline, risk_tolerance, chattiness, ambition, is_leader) VALUES (?,?,?,?,?,?,?,?,?,?) "
			+ "ON DUPLICATE KEY UPDATE bot_name=VALUES(bot_name), aggression=VALUES(aggression), loyalty=VALUES(loyalty), greed=VALUES(greed), discipline=VALUES(discipline), risk_tolerance=VALUES(risk_tolerance), chattiness=VALUES(chattiness), ambition=VALUES(ambition), is_leader=VALUES(is_leader)";
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(sql))
		{
			st.setInt(1, p.botId());
			st.setString(2, p.botName());
			st.setFloat(3, p.aggression());
			st.setFloat(4, p.loyalty());
			st.setFloat(5, p.greed());
			st.setFloat(6, p.discipline());
			st.setFloat(7, p.riskTolerance());
			st.setFloat(8, p.chattiness());
			st.setFloat(9, p.ambition());
			st.setInt(10, p.isLeader() ? 1 : 0);
			st.executeUpdate();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("bot_profile upsert failed for " + p.botId(), e);
		}
	}

	public BotProfile find(int botId)
	{
		final String sql = "SELECT bot_name, aggression, loyalty, greed, discipline, risk_tolerance, chattiness, ambition, is_leader FROM bot_profile WHERE bot_id=?";
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(sql))
		{
			st.setInt(1, botId);
			try (ResultSet rs = st.executeQuery())
			{
				if (!rs.next())
				{
					return null;
				}
				return new BotProfile(botId, rs.getString(1), rs.getFloat(2), rs.getFloat(3), rs.getFloat(4), rs.getFloat(5), rs.getFloat(6), rs.getFloat(7), rs.getFloat(8), rs.getByte(9) != 0);
			}
		}
		catch (Exception e)
		{
			throw new IllegalStateException("bot_profile find failed for " + botId, e);
		}
	}

	public int count()
	{
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement("SELECT COUNT(*) FROM bot_profile"); ResultSet rs = st.executeQuery())
		{
			rs.next();
			return rs.getInt(1);
		}
		catch (Exception e)
		{
			throw new IllegalStateException("bot_profile count failed", e);
		}
	}

	public void delete(int botId)
	{
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement("DELETE FROM bot_profile WHERE bot_id=?"))
		{
			st.setInt(1, botId);
			st.executeUpdate();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("bot_profile delete failed for " + botId, e);
		}
	}
}
