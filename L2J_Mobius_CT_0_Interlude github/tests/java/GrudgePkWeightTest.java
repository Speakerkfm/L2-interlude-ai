import java.sql.Connection;
import java.sql.DriverManager;
import java.util.function.Supplier;

/**
 * Wi 2.4 red harness: PK kills weigh more (§8.6) — a kill by a red-handed
 * (karma > 0) attacker creates a grudge with severity +2.
 */
public class GrudgePkWeightTest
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
			System.out.println("GrudgePkWeightTest SKIP (no local mysql)");
			return;
		}
		final var dao = new com.livingworlds.botai.persistence.GrudgeDao(db);
		final var svc = new com.livingworlds.botai.mind.GrudgeService(dao);
		final int victim = 990_201;
		final int cleanKiller = 990_202;
		final int redKiller = 990_203;
		dao.deleteForVictim(victim);

		// ordinary kill: severity 1
		svc.onBotDeath(victim, cleanKiller, false, "field", false, 0);
		// PK kill (killer carries karma): severity 1 + 2 = 3
		svc.onBotDeath(victim, redKiller, true, "field", false, 4);

		final var open = dao.openFor(victim);
		int cleanSev = 0;
		int redSev = 0;
		for (var g : open)
		{
			if (g.killerId() == cleanKiller)
			{
				cleanSev += g.severity();
			}
			if (g.killerId() == redKiller)
			{
				redSev += g.severity();
			}
		}
		check("ordinary-kill-1", cleanSev == 1, "clean kill severity=" + cleanSev);
		check("pk-kill-3", redSev == 3, "red kill severity=" + redSev);
		// and the service sees the escalation
		check("service-sees-pk", svc.openSeverityFor(victim, redKiller) == 3, "service severity for red killer");

		dao.deleteForVictim(victim);
		System.out.println(_failures == 0 ? "GrudgePkWeightTest OK (0 failures)" : "GrudgePkWeightTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
