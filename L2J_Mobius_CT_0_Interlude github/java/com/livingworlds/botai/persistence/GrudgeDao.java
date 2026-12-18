package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * bot_grudge persistence (Wi 2.1). Game-free, Supplier<Connection>.
 */
public class GrudgeDao
{
private final Supplier<Connection> _db;

public GrudgeDao(Supplier<Connection> db)
{
	_db = db;
}

	public long add(int victimId, int killerId, boolean killerIsPc, String spot, int severity)
	{
		final String sql = "INSERT INTO bot_grudge (victim_id, killer_id, killer_is_pc, spot, severity, decay_at, settled) VALUES (?,?,?,?,?,DATE_ADD(NOW(), INTERVAL 7 DAY),0)";
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(sql, java.sql.Statement.RETURN_GENERATED_KEYS))
		{
			st.setInt(1, victimId);
			st.setInt(2, killerId);
			st.setInt(3, killerIsPc ? 1 : 0);
			st.setString(4, spot);
			st.setInt(5, severity);
			st.executeUpdate();
			try (java.sql.ResultSet rs = st.getGeneratedKeys())
			{
				rs.next();
				return rs.getLong(1);
			}
		}
		catch (Exception e)
		{
			throw new IllegalStateException("grudge insert failed", e);
		}
	}

	/** Open grudges for the victim, oldest first — the revenge candidate list. */
	public List<BotGrudge> openFor(int victimId)
	{
		final String sql = "SELECT id, killer_id, killer_is_pc, spot, severity, UNIX_TIMESTAMP(decay_at), settled FROM bot_grudge WHERE victim_id=? AND settled=0 ORDER BY id";
		final List<BotGrudge> out = new ArrayList<>();
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement(sql))
		{
			st.setInt(1, victimId);
			try (java.sql.ResultSet rs = st.executeQuery())
			{
					while (rs.next())
					{
						final long decaySec = rs.getLong(6); // UNIX_TIMESTAMP: 0 = NULL = no decay
						out.add(new BotGrudge(rs.getLong(1), victimId, rs.getInt(2), rs.getByte(3) != 0, rs.getString(4), rs.getInt(5), decaySec == 0 ? 0 : (decaySec * 1000L), rs.getByte(7) != 0));
					}
			}
			return out;
		}
		catch (Exception e)
		{
			throw new IllegalStateException("grudge select failed for " + victimId, e);
		}
	}

	public void settle(long id)
	{
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement("UPDATE bot_grudge SET settled=1 WHERE id=?"))
		{
			st.setLong(1, id);
			st.executeUpdate();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("grudge settle failed for " + id, e);
		}
	}

	public void deleteForVictim(int victimId)
	{
		try (Connection con = _db.get(); PreparedStatement st = con.prepareStatement("DELETE FROM bot_grudge WHERE victim_id=?"))
		{
			st.setInt(1, victimId);
			st.executeUpdate();
		}
		catch (Exception e)
		{
			throw new IllegalStateException("grudge delete failed for " + victimId, e);
		}
	}
}
