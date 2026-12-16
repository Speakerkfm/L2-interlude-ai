import java.sql.Connection;
import java.sql.DriverManager;
import java.util.function.Supplier;

/**
 * Wi 2.3 red→green: DEATH event → grudge row → open severity visible to the
 * L1 scan path (GrudgeService cache), all against the dev schema.
 */
public class GrudgeFlowTest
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
			System.out.println("GrudgeFlowTest SKIP (no local mysql)");
			return;
		}
		final var dao = new com.livingworlds.botai.persistence.GrudgeDao(db);
		final var svc = new com.livingworlds.botai.mind.GrudgeService(dao);
		final int victim = 990_101;
		final int killer = 990_102;
		dao.deleteForVictim(victim);

		check("clean-slate", svc.openSeverityFor(victim, killer) == 0, "must start at 0");

		// a solo kill: severity 1
		svc.onBotDeath(victim, killer, false, "Cruma Tower", false);
		check("solo-grudge", svc.openSeverityFor(victim, killer) == 1, "severity 1 after solo kill");

		// a group kill on top: severity 2 more
		svc.onBotDeath(victim, killer, false, "Cruma Tower", true);
		check("group-escalates", svc.openSeverityFor(victim, killer) == 3, "1+2=3 after group kill");

		// another victim's grudge must not leak
		check("no-leak", svc.openSeverityFor(victim, 990_103) == 0, "unrelated killer must be 0");

		// the DEATH bus event maps to the same path
		dao.deleteForVictim(victim);
		svc.onEvent(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.DEATH, victim, killer, 1));
		check("event-path", svc.openSeverityFor(victim, killer) >= 1, "DEATH event creates a grudge");

		// settle closes it
		svc.invalidate(victim);
		final var open = dao.openFor(victim);
		for (var g : open)
		{
			dao.settle(g.id());
		}
		check("settled", svc.openSeverityFor(victim, killer) == 0, "settled grudges stop counting");

		dao.deleteForVictim(victim);
		System.out.println(_failures == 0 ? "GrudgeFlowTest OK (0 failures)" : "GrudgeFlowTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
