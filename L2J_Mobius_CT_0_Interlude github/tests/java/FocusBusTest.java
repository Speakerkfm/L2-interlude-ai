/*
 * Wi [PHASE-1.4] assist-protocol acceptance harness (spec docs/specs/phase-1/assist-protocol.md AC2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * FocusBus: the party-focus broadcast of §12.2 — the leader publishes the
 * focus target, members read it; entries expire (dead/vanished target is the
 * publisher's job to refresh, TTL is the safety net).
 *
 * Checks: publish/current, TTL expiry, retarget overwrite, party isolation,
 * null safety.
 */
public class FocusBusTest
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
		final var bus = new com.livingworlds.botai.layers.FocusBus();

		// empty bus
		check("empty", bus.current(1L) == null, "no focus for unknown party");

		// publish / current
		bus.publish(1L, 10L, 777L, 10_000L);
		final var f = bus.current(1L);
		check("published", (f != null) && (f.leaderId() == 10L) && (f.targetObjectId() == 777L), "focus roundtrip: " + f);

		// retarget overwrites
		bus.publish(1L, 10L, 888L, 10_000L);
		check("retarget", bus.current(1L).targetObjectId() == 888L, "latest publish wins");

		// party isolation
		bus.publish(2L, 20L, 999L, 10_000L);
		check("isolated", bus.current(1L).targetObjectId() == 888L && bus.current(2L).targetObjectId() == 999L, "parties do not see each other's focus");

		// TTL expiry (wall-clock; 150 ms budget)
		bus.publish(3L, 30L, 555L, 60L);
		check("ttl-live", bus.current(3L) != null, "fresh focus visible");
		Thread.sleep(120);
		check("ttl-expired", bus.current(3L) == null, "stale focus must expire");

		// the publisher refreshes the TTL on republish
		bus.publish(4L, 40L, 444L, 80L);
		Thread.sleep(50);
		bus.publish(4L, 40L, 444L, 80L);
		Thread.sleep(50);
		check("ttl-refreshed", bus.current(4L) != null, "republish extends life");

		// null/zero safety
		bus.publish(0L, 0L, 0L, 0L);
		check("zero-party", bus.current(0L) == null, "zero-TTL entry is already expired");
		check("negative-party", bus.current(-1L) == null, "unknown negative party -> null");

		System.out.println(_failures == 0 ? "FocusBusTest OK (0 failures)" : "FocusBusTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
