import java.util.Map;

/**
 * Wi 2.7 red harness: the presence registry (§9.8.1) — event updates, TTL
 * aging, intel delay, anchor occupancy. Time is injected as a long clock so
 * the harness never sleeps.
 */
public class PresenceRegistryTest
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
		// smaller TTL/delay via config defaults are read in the registry; the
		// harness uses its own clock, so real seconds are fine.
		final var R = com.livingworlds.botai.director.PresenceRegistry.class;
		final var reg = new com.livingworlds.botai.director.PresenceRegistry();

		final long t0 = 1_000_000L;
		final String anchor = "cruma-1";

		// enter -> visible after the intel delay, not before
		reg.onZoneEnter(11L, anchor, 5, t0);
		check("intel-hidden", reg.snapshot(t0 + 1_000).partiesAt(anchor) == 0, "fresh entry must respect intelDelaySec");
		check("intel-visible", reg.snapshot(t0 + 61_000L).partiesAt(anchor) == 1, "entry visible after delay");

		// second party on the same anchor -> occupancy 2
		reg.onZoneEnter(22L, anchor, 5, t0 + 5_000);
		check("occupancy-2", reg.snapshot(t0 + 70_000L).partiesAt(anchor) == 2, "two parties must count");

		// leave -> gone from the next snapshot
		reg.onZoneLeave(11L, anchor, t0 + 80_000);
		check("leave", reg.snapshot(t0 + 145_000L).partiesAt(anchor) == 1, "leaver must drop");

		// TTL aging: the remaining party entered at t0+5s; after presenceTtlSec
		// without refresh it disappears even without a leave event
		check("ttl-aged", reg.snapshot(t0 + 5_000 + 301_000L).partiesAt(anchor) == 0, "stale record must age out");

		// heartbeat refresh keeps the party alive past the TTL (timings derive
		// from the config constants — no magic seconds)
		final long delayMs = com.livingworlds.botai.config.BotAiConfig.INTEL_DELAY_SEC * 1000L;
		final long ttlMs = com.livingworlds.botai.config.BotAiConfig.PRESENCE_TTL_SEC * 1000L;
		reg.onZoneEnter(33L, "deathpass-2", 5, t0);
		reg.onHeartbeat(33L, "deathpass-2", t0 + ttlMs / 2);
		check("heartbeat", reg.snapshot(t0 + delayMs + 1_000L).partiesAt("deathpass-2") == 1, "enter visible after delay");
		check("heartbeat-visible", reg.snapshot(t0 + ttlMs + delayMs + 1_000L).partiesAt("deathpass-2") == 1, "heartbeat refresh survives TTL");

		// occupancy map for the spot picker
		reg.onZoneEnter(44L, "cruma-1", 9, t0 + ttlMs / 2);
		final Map<String, Integer> occ = reg.snapshot(t0 + ttlMs + delayMs + 1_000L).occupancy();
		check("occupancy-map", occ.getOrDefault("cruma-1", 0) >= 1, "map content " + occ);

		System.out.println(_failures == 0 ? "PresenceRegistryTest OK (0 failures)" : "PresenceRegistryTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
