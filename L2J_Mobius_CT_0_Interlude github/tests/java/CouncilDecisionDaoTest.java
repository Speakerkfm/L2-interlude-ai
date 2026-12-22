import java.sql.DriverManager;
import java.sql.ResultSet;
import java.util.function.Supplier;

import com.livingworlds.botai.persistence.CouncilDecisionDao;

/**
 * Wi 3.2 red harness: council_decision audit trail (pattern of Wi 2.1 DAO tests).
 */
public class CouncilDecisionDaoTest
{
	static int fails = 0;

	static void check(boolean ok, String what)
	{
		if (ok)
		{
			System.out.println("PASS " + what);
		}
		else
		{
			fails++;
			System.out.println("FAIL " + what);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final Supplier<java.sql.Connection> db = () ->
		{
			try
			{
				return DriverManager.getConnection("jdbc:mysql://localhost/l2jmobiusinterlude_dev", "root", "");
			}
			catch (Exception e)
			{
				throw new RuntimeException(e);
			}
		};
		// Same pattern as PersistenceDaoTest: probe the dev mysql once and SKIP
		// (exit 0) where there is none - CI runners have no local database.
		try
		{
			db.get().close();
		}
		catch (Throwable e)
		{
			System.out.println("CouncilDecisionDaoTest SKIP (no local mysql: " + e.getClass().getSimpleName() + ")");
			return;
		}
		final CouncilDecisionDao dao = new CouncilDecisionDao(db);
		final int clan = 9901 + (int) (System.currentTimeMillis() % 1000);
		dao.log(clan, "WAR_REVIEW", "war_declare", "{\"target\":\"RAVENS\"}", 0.82, "обиды перешли порог", "APPLIED", null);
		dao.log(clan, "WAR_REVIEW", "war_declare", "{\"target\":\"IRON\"}", 0.30, "казна мала", "REJECTED", "treasury below warReserve");
		dao.log(clan, "DIPLOMACY_REPLY", "hold", "{}", null, "LLM недоступен", "FALLBACK", null);
		try (java.sql.Connection c = db.get())
		{
			final ResultSet rs = c.createStatement().executeQuery("SELECT decision_point, action, verdict, reject_reason FROM council_decision WHERE clan_id=" + clan + " ORDER BY id");
			int n = 0;
			boolean sawRejected = false;
			boolean sawFallback = false;
			while (rs.next())
			{
				n++;
				sawRejected |= "REJECTED".equals(rs.getString(3)) && rs.getString(4) != null;
				sawFallback |= "FALLBACK".equals(rs.getString(3));
			}
			check(n == 3, "AC2 three rows persisted (" + n + ")");
			check(sawRejected && sawFallback, "AC2 verdicts with reasons");
			c.createStatement().executeUpdate("DELETE FROM council_decision WHERE clan_id=" + clan);
		}
		System.out.println(fails == 0 ? "== CouncilDecisionDaoTest OK ==" : "== CouncilDecisionDaoTest FAILURES: " + fails + " ==");
		System.exit(fails == 0 ? 0 : 1);
	}
}
