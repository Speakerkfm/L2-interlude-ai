/**
 * Wi 4.1 red harness: spot claim/contest (§9.1). Game-free layers
 * (SpotClaims, ContestUtility) + WarEventDao against dev MySQL.
 */
public class SpotContestTest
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
		final long MIN = 60_000L;
		final long TTL = com.livingworlds.botai.config.BotAiConfig.SPOT_CLAIM_MINUTES * MIN;
		final var claims = new com.livingworlds.botai.social.SpotClaims();

		// claim: touch creates, refresh keeps alive, TTL expires
		claims.touch("cruma-tower-2", 42L, 32, 3, 0L);
		check("claim-created", claims.claimOf("cruma-tower-2", 0L) != null, "touch must create a claim");
		claims.touch("cruma-tower-2", 42L, 32, 3, TTL / 2);
		check("claim-refreshed", claims.claimOf("cruma-tower-2", TTL - 1) != null, "refresh must extend TTL");
		check("claim-expired", claims.claimOf("cruma-tower-2", TTL + TTL / 2 + 1) == null, "claim must expire after idling past TTL (last touch at TTL/2)");
		check("owner-check", claims.isOwner("cruma-tower-2", 42L, 0L), "owner party must match");
		check("not-owner", !claims.isOwner("cruma-tower-2", 43L, 0L), "stranger party is not the owner");
		check("no-claim-elsewhere", claims.claimOf("deaths-pass-1", 0L) == null, "untouched anchor has no claim");

		// density gate: contest only at >= SPOT_CONTEST_DENSITY stranger parties
		final int D = com.livingworlds.botai.config.BotAiConfig.SPOT_CONTEST_DENSITY;
		claims.touch("ant-nest-3", 100L, 41, 2, 0L);
		check("density-below", !claims.shouldContest("ant-nest-3", 100L, D - 1, 0L), (D - 1) + " strangers must not contest (threshold " + D + ")");
		check("density-at", claims.shouldContest("ant-nest-3", 100L, D, 0L), D + " strangers must contest");
		check("density-owner-absent", claims.claimOf("ant-nest-3", 10 * TTL) == null && !claims.shouldContest("ant-nest-3", 100L, D, 10 * TTL), "no contest without a live claim");

		// ultimatum: once per (anchor, A, B) inside cooldown, fresh pair allowed
		check("ultimatum-open", claims.openUltimatum("ant-nest-3", 100L, 200L, 0L), "first ultimatum must be allowed");
		check("ultimatum-cooldown", !claims.openUltimatum("ant-nest-3", 100L, 200L, com.livingworlds.botai.config.BotAiConfig.SPOT_ULTIMATUM_COOLDOWN_SEC * 1000L - 1), "same pair must cool down");
		check("ultimatum-after-cooldown", claims.openUltimatum("ant-nest-3", 100L, 200L, com.livingworlds.botai.config.BotAiConfig.SPOT_ULTIMATUM_COOLDOWN_SEC * 1000L + 1), "pair may retry after cooldown");
		check("ultimatum-other-pair", claims.openUltimatum("ant-nest-3", 100L, 300L, 0L), "different pair is not blocked");
		check("ultimatum-other-anchor", claims.openUltimatum("giant-s-cave-1", 100L, 200L, 0L), "different anchor is not blocked");

		// utility: fight when strong/aggressive, withdraw when outmatched
		final var U = com.livingworlds.botai.social.ContestUtility.class;
		check("fight-strong", com.livingworlds.botai.social.ContestUtility.decide(2.0, 0.5, 0.5, 0) == com.livingworlds.botai.social.ContestUtility.Decision.FIGHT, "2x strength must fight");
		check("withdraw-weak", com.livingworlds.botai.social.ContestUtility.decide(0.3, 0.2, 0.2, 0) == com.livingworlds.botai.social.ContestUtility.Decision.WITHDRAW, "0.3x strength pacifist must withdraw");
		check("grudge-fights-weak", com.livingworlds.botai.social.ContestUtility.decide(0.45, 0.5, 0.5, 5) == com.livingworlds.botai.social.ContestUtility.Decision.FIGHT, "grudge heat must push a marginal case to fight");
		check("never-suicidal", com.livingworlds.botai.social.ContestUtility.decide(0.05, 1.0, 1.0, 0) == com.livingworlds.botai.social.ContestUtility.Decision.WITHDRAW, "0.05x strength is suicide even for berserkers");
		int fights = 0;
		for (double r = 0.5; r <= 1.6; r += 0.1)
		{
			if (com.livingworlds.botai.social.ContestUtility.decide(r, 0.5, 0.5, 0) == com.livingworlds.botai.social.ContestUtility.Decision.FIGHT)
			{
				fights++;
			}
		}
		check("monotone-strength", fights >= 6, "more strength must mean more fights across 0.5..1.5, got " + fights);

		// DAO: record + count + readback (dev MySQL)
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
		final var dao = new com.livingworlds.botai.persistence.WarEventDao(db);
		dao.deleteByNotePrefix("wi41-test%");
		final long id = dao.record("SPOT_CONTEST", null, 11, 22, 11, 6, "cruma-tower-2", "wi41-test-a");
		check("dao-record", id > 0, "record must return generated id");
		final var rows = dao.findByNotePrefix("wi41-test%");
		check("dao-readback", rows.size() == 1 && "SPOT_CONTEST".equals(rows.get(0)[0]) && Integer.parseInt(rows.get(0)[1]) == 11 && "cruma-tower-2".equals(rows.get(0)[2]), "row must read back type/winner/spot, got " + rows);
		dao.deleteByNotePrefix("wi41-test%");
		check("dao-cleanup", dao.findByNotePrefix("wi41-test%").isEmpty(), "cleanup must remove test rows");

		System.out.println(_failures == 0 ? "SpotContestTest OK (0 failures)" : "SpotContestTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
