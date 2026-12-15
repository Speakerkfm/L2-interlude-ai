import java.sql.Connection;
import java.sql.DriverManager;
import java.util.function.Supplier;

/**
 * Wi 2.1 red harness: bot_profile / bot_grudge / bot_relations DAO roundtrips
 * against the dev schema. Game-free: the DAO gets its connections from a
 * Supplier so run_all compiles it without the server classpath.
 */
public class PersistenceDaoTest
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

	public static void main(String[] args) throws Exception
	{
		final String url = "jdbc:mysql://127.0.0.1:3306/l2jmobiusinterlude_dev?useSSL=false&allowPublicKeyRetrieval=true";
		final Supplier<Connection> db;
		try
		{
			Class.forName("com.mysql.cj.jdbc.Driver");
			db = () -> {
				try
				{
					return DriverManager.getConnection(url, "root", "");
				}
				catch (Exception e)
				{
					throw new RuntimeException(e);
				}
			};
			db.get().close();
		}
				catch (Throwable e)
		{
			System.out.println("PersistenceDaoTest SKIP (no local mysql: " + e.getClass().getSimpleName() + ")");
			return;
		}

		// --- profile roundtrip ------------------------------------------------
		com.livingworlds.botai.persistence.BotProfileDao profiles = new com.livingworlds.botai.persistence.BotProfileDao(db);
		final int bid = 990_001;
		profiles.delete(bid);
		final com.livingworlds.botai.persistence.BotProfile seeded = new com.livingworlds.botai.persistence.BotProfile(bid, "TestBot", 0.9f, 0.1f, 0.8f, 0.7f, 0.6f, 0.5f, 0.4f, true);
		profiles.upsert(seeded);
		final var back = profiles.find(bid);
		check("profile-roundtrip", back != null && back.aggression() == 0.9f && back.isLeader() && back.botName().equals("TestBot"), "read back " + back);
		final var updated = new com.livingworlds.botai.persistence.BotProfile(bid, "TestBot", 0.2f, 0.1f, 0.8f, 0.7f, 0.6f, 0.5f, 0.4f, false);
		profiles.upsert(updated);
		check("profile-update", profiles.find(bid).aggression() == 0.2f && !profiles.find(bid).isLeader(), "update not persisted");

		// --- grudges ----------------------------------------------------------
		com.livingworlds.botai.persistence.GrudgeDao grudges = new com.livingworlds.botai.persistence.GrudgeDao(db);
		grudges.deleteForVictim(bid);
		grudges.add(bid, 990_002, false, "Cruma Tower", 2);
		grudges.add(bid, 990_003, true, "Death Pass", 5);
		final var open = grudges.openFor(bid);
		check("grudge-open", open.size() == 2 && open.get(0).killerId() == 990_002, "open list " + open.size());
		check("grudge-fields", open.get(1).killerIsPc() && open.get(1).severity() == 5 && "Death Pass".equals(open.get(1).spot()), "fields wrong");
		grudges.settle(open.get(0).id());
		check("grudge-settle", grudges.openFor(bid).size() == 1, "settled still open");

		// --- relations --------------------------------------------------------
		com.livingworlds.botai.persistence.RelationsDao relations = new com.livingworlds.botai.persistence.RelationsDao(db);
		relations.delete(bid);
		relations.adjustTrust(bid, 990_002, 40);
		relations.adjustTrust(bid, 990_002, 30);
		check("trust-accumulates", relations.trustBetween(bid, 990_002) == 70, "trust " + relations.trustBetween(bid, 990_002));
		relations.adjustTrust(bid, 990_002, 100); // clamp at +100
		check("trust-clamp-high", relations.trustBetween(bid, 990_002) == 100, "no clamp high");
		relations.adjustTrust(bid, 990_002, -500); // clamp at -100
		check("trust-clamp-low", relations.trustBetween(bid, 990_002) == -100, "no clamp low");
		relations.adjustTrust(990_009, bid, 10); // unsorted pair: stored bot_a < bot_b
		check("trust-normalized", relations.trustBetween(bid, 990_009) == 10, "pair order not normalized");

		// cleanup so reruns are clean
		profiles.delete(bid);
		grudges.deleteForVictim(bid);
		relations.delete(bid);

		System.out.println(_failures == 0 ? "PersistenceDaoTest OK (0 failures)" : "PersistenceDaoTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
