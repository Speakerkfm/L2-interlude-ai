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
import com.livingworlds.botai.layers.FocusBus;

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


		// --- §10 map-growth: dissolved parties must not linger as empty shells ---
		FocusBus leak = new FocusBus();
		leak.claim(900L, 1L, 501L, 4, 1L); // ttl 1ms: the claim dies at once
		try
		{
			Thread.sleep(5L);
		}
		catch (InterruptedException ie)
		{
		}
		leak.claim(900L, 2L, 502L, 4, 60_000L); // the party re-claims: entry prune drops the dead 501 list
		final java.util.Map<?, ?> partyClaims = (java.util.Map<?, ?>) ((java.util.Map<?, ?>) field(leak, "_claimsByParty")).get(Long.valueOf(900L));
		check("claim-shells-pruned", partyClaims != null && partyClaims.size() == 1, "only the live target's list survives, got " + (partyClaims == null ? -1 : partyClaims.size()));
		leak.publish(901L, 3L, 503L, 1L); // a focus that dies at once
		try
		{
			Thread.sleep(5L);
		}
		catch (InterruptedException ie)
		{
		}
		leak.publish(902L, 4L, 504L, 60_000L); // any later publish sweeps the expired 901 entry
		final java.util.Map<?, ?> focusByParty = (java.util.Map<?, ?>) field(leak, "_focusByParty");
		check("expired-focus-swept", focusByParty.size() == 1 && focusByParty.containsKey(Long.valueOf(902L)), "the dead party's focus entry is gone, size=" + focusByParty.size());

		System.out.println(_failures == 0 ? "FocusBusTest OK (0 failures)" : "FocusBusTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
