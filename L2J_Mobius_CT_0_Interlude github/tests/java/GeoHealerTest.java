import com.livingworlds.botai.director.GeoHealer;
import com.livingworlds.botai.director.GeoAction;

/**
 * Wi 4.10 red harness: асинхронный целитель геодаты.
 * Детектор стояния в travel, эскалация действий, чёрный список
 * клеток с TTL, повторное открытие бенчмарков якорей.
 */
public class GeoHealerTest
{
	static int _fails = 0;

	static void check(String name, boolean cond, String detail)
	{
		System.out.println((cond ? "PASS " : "FAIL ") + name + (detail == null ? "" : ": " + detail));
		if (!cond)
		{
			_fails++;
		}
	}

	public static void main(String[] args)
	{
		final int WINDOW = 45;
		final int MIN_DELTA = 150;
		final int SPOT_TTL = 30; // мин
		final int BENCH_RETRY = 30; // мин
		final var h = new GeoHealer(WINDOW, MIN_DELTA, SPOT_TTL, BENCH_RETRY, 8);
		final long t0 = 1_700_000_000_000L;

		// 1) стояние в travel -> страйк -> NUDGE
		for (int i = 0; i <= WINDOW; i++)
		{
			h.observe(1, 1000, 2000, 0, true, t0 + i * 1000L);
		}
		final GeoAction a1 = h.pollAction(1, t0 + (WINDOW + 1) * 1000L);
		check("stuck-travel-nudge", a1 == GeoAction.NUDGE, "first strike must NUDGE, got " + a1);

		// 2) бой (не travel) -> без действий, сколько ни стой
		for (int i = 0; i <= WINDOW * 2; i++)
		{
			h.observe(2, 5000, 5000, 0, false, t0 + i * 1000L);
		}
		check("combat-no-action", h.pollAction(2, t0 + (WINDOW * 2 + 1) * 1000L) == GeoAction.NOOP, "combat standing is not stuck");

		// 3) движущийся бот -> NOOP
		for (int i = 0; i <= WINDOW * 2; i++)
		{
			h.observe(3, 1000 + i * 300, 2000, 0, true, t0 + i * 1000L);
		}
		check("moving-noop", h.pollAction(3, t0 + (WINDOW * 2 + 1) * 1000L) == GeoAction.NOOP, "moving bot is not stuck");

		// 4) эскалация: 3+ страйка -> TELEPORT_SAFE, 8+ -> DEMOTE
		GeoAction a3 = GeoAction.NOOP;
		GeoAction a8 = GeoAction.NOOP;
		for (int round = 2; round <= 9; round++)
		{
			final long rt = t0 + round * 60_000L;
			for (int i = 0; i <= WINDOW; i++)
			{
				h.observe(1, 1000, 2000, 0, true, rt + i * 1000L);
			}
			final GeoAction a = h.pollAction(1, rt + (WINDOW + 1) * 1000L);
			if (round == 3)
			{
				a3 = a;
			}
			if (round == 8)
			{
				a8 = a;
			}
		}
		check("escalate-teleport", a3 == GeoAction.TELEPORT_SAFE, "strike 3 must TELEPORT_SAFE, got " + a3);
		check("escalate-demote", a8 == GeoAction.DEMOTE, "strike 8 must DEMOTE, got " + a8);

		// 5) чёрный список клеток: 3 разных бота в одной клетке
		final long bt = t0 + 10 * 60_000L;
		for (int bot = 10; bot <= 12; bot++)
		{
			for (int i = 0; i <= WINDOW; i++)
			{
				h.observe(bot, 90_000, 90_000, 0, true, bt + i * 1000L); // одна клетка 512х512
			}
			h.pollAction(bot, bt + (WINDOW + 1) * 1000L);
		}
		check("blackspot-listed", h.spotBlacklisted(90_100, 90_100, bt + 60_000L), "cell with 3 strikes must be blacklisted");

		// TTL: через 30 минут клетка снова доступна
		check("blackspot-ttl", !h.spotBlacklisted(90_100, 90_100, bt + (SPOT_TTL + 1) * 60_000L), "blacklist must expire");

		// 6) бенчмарк якоря: активен сразу, снят по TTL
		final long benchedAt = t0;
		check("anchor-bench-active", h.anchorBenchActive("tower-of-insolence-8", benchedAt, benchedAt + 60_000L), "bench active right after benching");
		check("anchor-bench-retry", !h.anchorBenchActive("tower-of-insolence-8", benchedAt, benchedAt + (BENCH_RETRY + 1) * 60_000L), "bench must lift after retry TTL");

		// 7) Wi 5.6 s1: страйки клетки персистятся в learned-стор (512-identity);
		// клетка набирает страйки только с NUDGE-эскалаций (1-2 на бота) —
		// два бота в одной клетке дают 4 страйка.
		final com.livingworlds.botai.director.GeoLearned learned = new com.livingworlds.botai.director.GeoLearned();
		final GeoHealer h2 = new GeoHealer(WINDOW, MIN_DELTA, SPOT_TTL, BENCH_RETRY, 8, learned);
		for (int bot = 0; bot < 2; bot++)
		{
			for (int i = 0; i < 2; i++)
			{
				h2.observe(77 + bot, 200_000, 200_000, 0, true, t0 + (bot * 4 + i) * (WINDOW + 1) * 1000L);
				h2.pollAction(77 + bot, t0 + (bot * 4 + i) * (WINDOW + 1) * 1000L + WINDOW * 1000L + 1);
			}
		}
		check("strikes-persist-to-learned", learned.stuckBlocked(200_000 / 512, 200_000 / 512, t0 + 6 * (WINDOW + 1) * 1000L, 60_000L), "healer NUDGE strikes must mark the 512-cell blocked in the learned store");
		check("neighbor-cell-clean", !learned.stuckBlocked(200_000 / 512 + 1, 200_000 / 512, t0 + 6 * (WINDOW + 1) * 1000L, 60_000L), "adjacent cell must stay clean");

		System.out.println(_fails == 0 ? "GeoHealerTest OK" : "GeoHealerTest FAILED (" + _fails + ")");
		System.exit(_fails == 0 ? 0 : 1);
	}
}
