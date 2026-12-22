/**
 * Wi 4.7 harness: mercenary contracts (§8.5) — publish gates, joins, daily
 * cap, settlement payouts against dev MySQL war_chest.
 */
public class MercServiceTest
{
	static int _failures = 0;

	static void check(String name, boolean cond, String detail)
	{
		if (cond)
		{
			System.out.println("PASS " + name);
		}
		else
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}


	static Object field(Object o, String name)
	{
		try
		{
			final java.lang.reflect.Field fld = o.getClass().getDeclaredField(name);
			fld.setAccessible(true);
			return fld.get(o);
		}
		catch (Exception e)
		{
			throw new RuntimeException(e);
		}
	}

	static int fieldSize(Object o, String name)
	{
		return ((java.util.Map<?, ?>) field(o, name)).size();
	}
	public static void main(String[] args)
	{
		final String url = "jdbc:mysql://127.0.0.1:3306/l2jmobiusinterlude_dev?useSSL=false&allowPublicKeyRetrieval=true";
		final java.util.function.Supplier<java.sql.Connection> db = () -> {
			try
			{
				return java.sql.DriverManager.getConnection(url, "root", "");
			}
			catch (java.sql.SQLException e)
			{
				throw new RuntimeException(e);
			}
		};
		final var chest = new com.livingworlds.botai.persistence.WarChestDao(db);
		final var svc = new com.livingworlds.botai.social.MercService(chest);
		final int CLAN = 990001;
		try (java.sql.Connection con = db.get(); java.sql.Statement st = con.createStatement())
		{
			st.executeUpdate("DELETE FROM war_chest WHERE clan_id = " + CLAN);
		}
		catch (Exception e)
		{
		}
		final long now = System.currentTimeMillis();

		// publish gates: thin chest -> no contract
		check("thin-chest", svc.publish(CLAN, "TEST", now) == null, "an empty chest cannot hire");
		svc.primeChest(CLAN, 1_000_000);
		check("chest-funded", chest.balance(CLAN) == 1_000_000, "priming must land in the chest");
		final var c1 = svc.publish(CLAN, "TEST", now);
		check("publish-ok", c1 != null && c1.reward == (long) (1_000_000 * com.livingworlds.botai.config.BotAiConfig.MERC_REWARD_SHARE_MAX), "reward must be the share cap of the chest, got " + (c1 == null ? -1 : c1.reward));
		check("newest", svc.newest(now) == c1, "the published contract is the newest");

		// joins and the daily cap
		check("join-ok", svc.join(c1, 111L, now), "a fresh player joins");
		for (int i = 0; i < com.livingworlds.botai.config.BotAiConfig.MERC_MAX_JOINS_PER_DAY; i++)
		{
			svc.join(c1, 222L, now);
		}
		check("daily-cap", !svc.join(c1, 222L, now), "the daily cap must refuse the next join");
		check("joined-two", svc.joinedPlayers(c1).size() >= 2, "both players are on the contract");

		// settlement: chest pays, contract closes
		final long before = chest.balance(CLAN);
		final int joined = svc.joinedCount(c1.id);
		final long paid = svc.settle(c1);
		check("settle-pays", paid == c1.reward * joined, "settlement math: paid=" + paid + " reward=" + c1.reward + " joined=" + joined);
		check("chest-deducted", chest.balance(CLAN) == before - paid, "chest must shrink by payout: before=" + before + " paid=" + paid + " now=" + chest.balance(CLAN));
		check("contract-closed", svc.newest(now) == null, "a settled contract disappears");

		try (java.sql.Connection con = db.get(); java.sql.Statement st = con.createStatement())
		{
			st.executeUpdate("DELETE FROM war_chest WHERE clan_id = " + CLAN);
		}
		catch (Exception e)
		{
		}
		check("cleanup", chest.balance(CLAN) == 0, "test chest drained");


		// --- §10 map-growth: yesterday's join counters prune in passing ---
		final long dayA = 86_400_000L * 500L;
		for (long p = 0; p < 700; p++)
		{
			svc.join(c1, p, dayA); // 700 day-500 keys, past the prune threshold
		}
		svc.join(c1, 999L, dayA + 3 * 86_400_000L); // a later-day join prunes day 500 in passing
		check("joins-prune-yesterday", fieldSize(svc, "_joinsToday") == 1, "only the fresh-day key survives, got " + fieldSize(svc, "_joinsToday"));

		System.out.println(_failures == 0 ? "MercServiceTest OK (0 failures)" : "MercServiceTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
