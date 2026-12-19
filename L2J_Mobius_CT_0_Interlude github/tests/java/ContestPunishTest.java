import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.social.ContestPunish;

/**
 * Owner request 2026-12-18: a spot holder may answer a weak ultimatum with a
 * punitive PK hunt; and repeated weak withdrawals temporarily divert the stream
 * of new demanders away from the anchor (global bench).
 */
public class ContestPunishTest
{
	private static int _fails = 0;

	public static void main(String[] args)
	{
		BotAiConfig.CONTEST_PUNISH_RATIO_MAX = 0.5;
		BotAiConfig.CONTEST_PUNISH_PROB = 0.25;
		BotAiConfig.CONTEST_PUNISH_HUNT_MIN = 10;
		BotAiConfig.CONTEST_PURGE_ABORT_SEC = 300;
		BotAiConfig.CONTEST_PURGE_COOLDOWN_SEC = 600;
		BotAiConfig.CONTEST_WITHDRAW_BENCH_MIN = 10;
		BotAiConfig.CONTEST_WITHDRAW_BENCH_STRIKES = 3;
		ContestPunish.clearForTest();
		long t0 = 1_700_000_000_000L;

		// shouldPunish: only weak demanders, probability roll decides.
		check("ratio above max never punishes", !ContestPunish.shouldPunish(0.8, () -> 0.0));
		check("ratio at max is eligible", ContestPunish.shouldPunish(0.5, () -> 0.0));
		check("lucky roll punishes", ContestPunish.shouldPunish(0.3, () -> 0.24));
		check("unlucky roll does not", !ContestPunish.shouldPunish(0.3, () -> 0.26));

		// Hunt registry: holder party owns the hunt, it expires.
		ContestPunish.hunt(77L, 555L, t0);
		check("holder sees the hunt", ContestPunish.huntedBy(555L, 77L, t0 + 60_000));
		check("other party does not", !ContestPunish.huntedBy(555L, 78L, t0 + 60_000));
		check("wrong target does not", !ContestPunish.huntedBy(556L, 77L, t0 + 60_000));
		check("hunt expires", !ContestPunish.huntedBy(555L, 77L, t0 + 10 * 60_000 + 1));

		// M34: a purge that killed nobody aborts and cools the target down.
		ContestPunish.clearForTest();
		ContestPunish.hunt(77L, 556L, t0);
		check("purge alive inside abort window", ContestPunish.huntedBy(556L, 77L, t0 + 299_000));
		check("purge aborts with no kill", !ContestPunish.huntedBy(556L, 77L, t0 + 301_000));
		ContestPunish.hunt(77L, 556L, t0 + 302_000); // cooldown blocks the reopen
		check("cooldown blocks re-hunt", !ContestPunish.huntedBy(556L, 77L, t0 + 303_000));
		ContestPunish.hunt(78L, 556L, t0 + 600_000); // cooldown is target-global
		check("cooldown covers other holders too", !ContestPunish.huntedBy(556L, 78L, t0 + 601_000));
		ContestPunish.hunt(77L, 557L, t0 + 600_000); // other targets unaffected
		check("other target huntable", ContestPunish.huntedBy(557L, 77L, t0 + 601_000));
		ContestPunish.onKill(557L);
		check("kill closes the hunt", !ContestPunish.huntedBy(557L, 77L, t0 + 602_000));

		// Location purge: an open hunt makes every foreign player on the hunted
		// anchor a target for the holder party, until the window closes.
		ContestPunish.clearForTest();
		ContestPunish.huntLocation(77L, "ruins-of-agony-2", t0);
		check("holder purges the location", ContestPunish.huntedHere("ruins-of-agony-2", 77L, t0 + 60_000));
		check("other location is not purged", !ContestPunish.huntedHere("cruma-1", 77L, t0 + 60_000));
		check("other party does not purge", !ContestPunish.huntedHere("ruins-of-agony-2", 78L, t0 + 60_000));
		check("purge window closes", !ContestPunish.huntedHere("ruins-of-agony-2", 77L, t0 + 10 * 60_000 + 1));
		ContestPunish.clearForTest();
		ContestPunish.huntLocation(77L, "cruma-1", t0);
		check("loc-purge aborts with no kill", !ContestPunish.huntedHere("cruma-1", 77L, t0 + 301_000));
		ContestPunish.huntLocation(77L, "cruma-1", t0 + 302_000);
		check("loc-purge cooldown blocks reopen", !ContestPunish.huntedHere("cruma-1", 77L, t0 + 303_000));

		// Withdraw bench: 3 weak withdrawals inside the window bench the anchor for everyone.
		ContestPunish.clearForTest();
		check("clean anchor not benched", !ContestPunish.withdrawBenched("ruins-of-agony-2", t0));
		ContestPunish.withdrawStrike("ruins-of-agony-2", t0);
		ContestPunish.withdrawStrike("ruins-of-agony-2", t0 + 60_000);
		check("two strikes not yet", !ContestPunish.withdrawBenched("ruins-of-agony-2", t0 + 120_000));
		ContestPunish.withdrawStrike("ruins-of-agony-2", t0 + 120_000);
		check("third strike benches", ContestPunish.withdrawBenched("ruins-of-agony-2", t0 + 120_001));
		check("bench expires", !ContestPunish.withdrawBenched("ruins-of-agony-2", t0 + 120_000 + 10 * 60_000 + 1));
		ContestPunish.clearForTest();
		ContestPunish.withdrawStrike("ruins-of-agony-2", t0);
		ContestPunish.withdrawStrike("ruins-of-agony-2", t0 + 20 * 60_000);
		ContestPunish.withdrawStrike("ruins-of-agony-2", t0 + 40 * 60_000);
		check("old strikes decay", !ContestPunish.withdrawBenched("ruins-of-agony-2", t0 + 40 * 60_001));
		check("other anchor unaffected", !ContestPunish.withdrawBenched("cruma-1", t0));

		System.out.println(_fails == 0 ? "ContestPunishTest: ALL OK" : "ContestPunishTest: " + _fails + " FAIL(s)");
		System.exit(_fails == 0 ? 0 : 1);
	}

	private static void check(String name, boolean ok)
	{
		if (!ok)
		{
			_fail();
			System.out.println("  FAIL: " + name);
		}
	}

	private static void _fail()
	{
		_fails++;
	}
}
