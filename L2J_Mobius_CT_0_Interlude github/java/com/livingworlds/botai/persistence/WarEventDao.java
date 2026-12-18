package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Wi 4.1: {@code war_event} (Прил. B with the §0.1 p.7 deviation — war_id
 * nullable, explicit clan columns; see docs/specs/phase-4/spot-contest.md).
 * Same game-free pattern as {@link GrudgeDao}: the production wiring injects
 * the server pool, harnesses inject DriverManager.
 */
public class WarEventDao
{
	private final Supplier<Connection> _db;

	public WarEventDao(Supplier<Connection> db)
	{
		_db = db;
	}

	/** Insert one incident row; returns the generated id. */
	public long record(String eventType, Long warId, Integer attackerClan, Integer victimClan, Integer winnerClan, int participants, String spot, String note)
	{
		final String sql = "INSERT INTO war_event (war_id, event_type, attacker_clan, victim_clan, winner_clan, participants, spot, note) VALUES (?,?,?,?,?,?,?,?)";
		try (Connection c = _db.get(); PreparedStatement ps = c.prepareStatement(sql, Statement.RETURN_GENERATED_KEYS))
		{
			if (warId == null)
			{
				ps.setNull(1, java.sql.Types.BIGINT);
			}
			else
			{
				ps.setLong(1, warId);
			}
			ps.setString(2, eventType);
			if (attackerClan == null)
			{
				ps.setNull(3, java.sql.Types.INTEGER);
			}
			else
			{
				ps.setInt(3, attackerClan);
			}
			if (victimClan == null)
			{
				ps.setNull(4, java.sql.Types.INTEGER);
			}
			else
			{
				ps.setInt(4, victimClan);
			}
			if (winnerClan == null)
			{
				ps.setNull(5, java.sql.Types.INTEGER);
			}
			else
			{
				ps.setInt(5, winnerClan);
			}
			ps.setInt(6, participants);
			ps.setString(7, spot);
			ps.setString(8, note);
			ps.executeUpdate();
			try (ResultSet keys = ps.getGeneratedKeys())
			{
				return keys.next() ? keys.getLong(1) : -1;
			}
		}
		catch (Exception e)
		{
			System.out.println("WarEventDao.record failed: " + e);
			return -1;
		}
	}

	/** Rows as {event_type, winner_clan, spot} strings, newest first. */
	public List<String[]> findByNotePrefix(String notePrefix)
	{
		final List<String[]> out = new ArrayList<>();
		final String sql = "SELECT event_type, COALESCE(winner_clan, -1), COALESCE(spot, ''), note FROM war_event WHERE note LIKE ? ORDER BY id DESC";
		try (Connection c = _db.get(); PreparedStatement ps = c.prepareStatement(sql))
		{
			ps.setString(1, notePrefix);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					out.add(new String[]
					{
						rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)
					});
				}
			}
		}
		catch (Exception e)
		{
			System.out.println("WarEventDao.findByNotePrefix failed: " + e);
		}
		return out;
	}

	public void deleteByNotePrefix(String notePrefix)
	{
		try (Connection c = _db.get(); PreparedStatement ps = c.prepareStatement("DELETE FROM war_event WHERE note LIKE ?"))
		{
			ps.setString(1, notePrefix);
			ps.executeUpdate();
		}
		catch (Exception e)
		{
			System.out.println("WarEventDao.deleteByNotePrefix failed: " + e);
		}
	}
}
