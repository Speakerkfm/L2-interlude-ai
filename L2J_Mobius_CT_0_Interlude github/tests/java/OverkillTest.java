/*
 * Wi [PHASE-1.5] overkill acceptance harness (spec docs/specs/phase-1/retreat-antizerg.md AC3).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * §12.4 overkill control: at most OVERKILL_LIMIT attackers per target inside
 * a party; the surplus attacker is denied and switches to the next scoring
 * target; claims expire (TTL) and are party-isolated.
 */
public class OverkillTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final int limit = com.livingworlds.botai.config.BotAiConfig.OVERKILL_LIMIT;
		final var bus = new com.livingworlds.botai.layers.FocusBus();

		// first `limit` claims granted
		for (int i = 1; i <= limit; i++)
		{
			check("claim-" + i, bus.claim(1L, i, 100L, limit, 10_000L), "claim " + i + " of " + limit);
		}
		// surplus denied
		check("claim-denied", !bus.claim(1L, limit + 1, 100L, limit, 10_000L), "surplus attacker must be denied");
		// idempotent re-claim by a holder
		check("claim-rehold", bus.claim(1L, 1, 100L, limit, 10_000L), "a holder re-claims its own slot");
		// another target in the same party is free
		check("claim-other-target", bus.claim(1L, limit + 1, 200L, limit, 10_000L), "next target is claimable");
		// party isolation: another party can fill the same target
		for (int i = 1; i <= limit; i++)
		{
			check("claim-party2-" + i, bus.claim(2L, i + 50, 100L, limit, 10_000L), "party 2 claim " + i);
		}
		check("claim-party2-denied", !bus.claim(2L, 99, 100L, limit, 10_000L), "party 2 also capped");

		// TTL expiry frees the slot
		bus.claim(3L, 1, 300L, limit, 60L);
		Thread.sleep(120);
		check("claim-after-ttl", bus.claim(3L, 2, 300L, limit, 10_000L), "expired claim frees the slot");

		// zero/negative guards
		check("claim-zero-party", !bus.claim(0L, 1, 1L, limit, 10_000L), "no party, no claim");
		check("claim-zero-ttl", !bus.claim(4L, 1, 1L, limit, 0L), "zero-TTL claim is void");

		System.out.println(_failures == 0 ? "OverkillTest OK (0 failures)" : "OverkillTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
