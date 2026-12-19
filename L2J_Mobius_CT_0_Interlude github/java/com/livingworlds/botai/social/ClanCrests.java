package com.livingworlds.botai.social;

import java.nio.ByteBuffer;
import java.util.Collection;

import org.l2jmobius.gameserver.data.sql.CrestTable;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.enums.CrestType;

/**
 * M31 (owner request 2026-12-19): every engine clan carries a crest. The
 * engine's own flow gates crests behind clan level 3 and an uploaded client
 * file; organic bot clans never get one. Deterministic 16x12 256-color BMP
 * per clan — name hash picks background, foreground and one of eight
 * emblems, so a clan keeps its look across restarts.
 */
public final class ClanCrests
{
	private ClanCrests()
	{
	}

	private static boolean _done = false;

	public static void assignAllOnce()
	{
		if (_done)
		{
			return;
		}
		final Collection<Clan> clans = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans();
		if ((clans == null) || clans.isEmpty())
		{
			return; // not booted yet — the next tick retries
		}
		int assigned = 0;
		for (Clan clan : clans)
		{
			if ((clan == null) || (clan.getCrestId() != 0))
			{
				continue;
			}
			try
			{
				final org.l2jmobius.gameserver.model.clan.Crest crest = CrestTable.getInstance().createCrest(bmp(clan.getName()), CrestType.PLEDGE);
				if (crest != null)
				{
					clan.changeClanCrest(crest.getId());
					assigned++;
				}
			}
			catch (Throwable t)
			{
				// one bad clan must not block the rest
			}
		}
		_done = true;
		if (assigned > 0)
		{
			System.out.println("[BotAi] clan crests assigned: " + assigned + " of " + clans.size());
		}
	}

	/** 16x12, 8bpp BI_RGB: 14 + 40 + 1024 palette + 12 rows x 16 bytes. */
	static byte[] bmp(String clanName)
	{
		final int h = Math.floorMod(clanName.hashCode(), 1 << 20);
		final int bgR = 40 + ((h >> 0) & 0x7F);
		final int bgG = 40 + ((h >> 7) & 0x7F);
		final int bgB = 40 + ((h >> 14) & 0x7F);
		final boolean lightBg = (bgR + bgG + bgB) > 300;
		final int fgR = lightBg ? 20 : 230;
		final int fgG = lightBg ? 20 : 230;
		final int fgB = lightBg ? 30 : 240;
		final int pattern = (h >> 3) & 7;

		final ByteBuffer pal = ByteBuffer.allocate(1024);
		pal.put(new byte[]
		{
			(byte) bgB, (byte) bgG, (byte) bgR, 0
		});
		pal.put(new byte[]
		{
			(byte) fgB, (byte) fgG, (byte) fgR, 0
		});
		pal.put(new byte[]
		{
			(byte) bgB, (byte) bgG, (byte) bgR, 0
		}); // index 2 = bg again (guard)
		while (pal.position() < 1024)
		{
			pal.put((byte) 0);
		}

		final ByteBuffer px = ByteBuffer.allocate(12 * 16);
		for (int row = 11; row >= 0; row--)
		{
			for (int col = 0; col < 16; col++)
			{
				px.put((byte) (emblem(pattern, col, row) ? 1 : 0));
			}
		}

		final ByteBuffer out = ByteBuffer.allocate(14 + 40 + 1024 + 192);
		out.put((byte) 'B').put((byte) 'M');
		out.putInt(1270).putInt(0).putInt(1078);
		out.putInt(40).putInt(16).putInt(12).putShort((short) 1).putShort((short) 8);
		out.putInt(0).putInt(192).putInt(0).putInt(0).putInt(0).putInt(0);
		out.put(pal.array());
		out.put(px.array());
		return out.array();
	}

	/** Eight emblems on a 16x12 field, (col, row) with row 0 at the TOP. */
	static boolean emblem(int pattern, int col, int row)
	{
		switch (pattern)
		{
			case 0:
				return Math.abs((col - 8) + (row - 6)) <= 1; // diagonal band
			case 1:
				return (col == 7) || (col == 8) || (row == 5) || (row == 6); // cross
			case 2:
				return Math.abs((15 - col) - row * 15 / 11) <= 1; // chevron
			case 3:
				return ((col < 8) == (row < 6)) && (col % 8 != 7) && (row % 6 != 5); // quarters
			case 4:
			{
				final double dx = col - 7.5;
				final double dy = (row - 5.5) * 4.0 / 3.0;
				return (dx * dx + dy * dy) <= 12.0; // disc
			}
			case 5:
				return (col % 4) < 2; // vertical stripes
			case 6:
				return (col == 0) || (col == 15) || (row == 0) || (row == 11) || ((Math.abs(col - 7) <= 1) && (Math.abs(row - 5) <= 1)); // border + dot
			default:
				return col <= (row * 16 / 12); // two triangles
		}
	}
}
