package com.livingworlds.botai.persistence;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.function.Supplier;

/**
 * Wi 4.7: {@code war_chest} (Прил. B) — the clan treasury mercenary
 * contracts draw from.
 */
public class WarChestDao
{
	private final Supplier<Connection> _db;

	public WarChestDao(Supplier<Connection> db)
	{
		_db = db;
	}

	/** Balance of the clan's chest; an unknown clan reads 0. */
	public long balance(int clanId)
	{
		try (Connection c = _db.get(); PreparedStatement ps = c.prepareStatement("SELECT adena FROM war_chest WHERE clan_id = ?"))
		{
			ps.setInt(1, clanId);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next() ? rs.getLong(1) : 0L;
			}
		}
		catch (Exception e)
		{
			System.out.println("WarChestDao.balance failed: " + e);
			return 0L;
		}
	}

	/** Add to the chest (income), clamped at zero floor. */
	public void add(int clanId, long adena)
	{
		upsertDelta(clanId, Math.max(0, adena));
	}

	/** Deduct from the chest; returns the new balance or -1 when short. */
	public long deduct(int clanId, long adena)
	{
		final long balance = balance(clanId);
		if (balance < adena)
		{
			return -1;
		}
		upsertDelta(clanId, -adena);
		return balance - adena;
	}

	private void upsertDelta(int clanId, long delta)
	{
		// raw delta in VALUES: a pre-clamped negative would zero every deduction
		// (same double-clamp bug class as GrudgeDao, Wi 2.1); deduct() already
		// refuses short chests, so a fresh row never starts below zero
		final String sql = "INSERT INTO war_chest (clan_id, adena) VALUES (?, ?) ON DUPLICATE KEY UPDATE adena = GREATEST(0, adena + VALUES(adena))";
		try (Connection c = _db.get(); PreparedStatement ps = c.prepareStatement(sql))
		{
			ps.setInt(1, clanId);
			ps.setLong(2, delta);
			ps.executeUpdate();
		}
		catch (Exception e)
		{
			System.out.println("WarChestDao.upsertDelta failed: " + e);
		}
	}
}
