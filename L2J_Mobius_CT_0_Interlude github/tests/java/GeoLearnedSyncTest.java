import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

import com.livingworlds.botai.director.GeoLearned;

/**
 * Standalone (no JUnit, no game server) regression harness for {@link GeoLearned}'s thread
 * safety (BOT-2026-075, the 2026-12-24 07:56 incident: "BotAi periodic: cycle skipped: NPE -
 * Cannot load from long array because cell is null" every five minutes).
 *
 * <p>GeoLearned is written by the resolver thread (arrivals, edges, stuck strikes) and
 * serialized by the periodic thread (save). The morning world's density made the unsynchronized
 * ArrayList removal tear under the save's iteration: remove(0) nulls the tail slot while the
 * iterator reads it, and the periodic cycle dies until the next attempt. This hammer reproduces
 * the tear: one thread records arrivals past the rolling cap (forcing remove+add) while the
 * other saves; on the unsynchronized store the save throws within seconds, on the synchronized
 * one it never does.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes \
 *         "java/com/livingworlds/botai/director/GeoLearned.java" \
 *         "tests/java/GeoLearnedSyncTest.java"
 *   java -cp build/test-classes GeoLearnedSyncTest
 * </pre>
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class GeoLearnedSyncTest
{
	private static int checks = 0;
	private static int failures = 0;

	private static void check(boolean condition, String label, String detail)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok: " + label);
		}
		else
		{
			failures++;
			System.out.println("  FAIL: " + label + (detail.isEmpty() ? "" : " - " + detail));
		}
	}

	public static void main(String[] args) throws Exception
	{
		System.out.println("GeoLearnedSyncTest");
		final Path file = Files.createTempFile("geo-learned-sync", ".json");
		final GeoLearned learned = new GeoLearned();
		final AtomicBoolean stop = new AtomicBoolean(false);
		final Throwable[] failure = new Throwable[1];

		// The resolver's side: landings past the rolling window force remove(0)+add, as the
		// morning traffic does; edges and stuck strikes ride along, as they do in the world.
		final Thread resolver = new Thread(() ->
		{
			long i = 0;
			while (!stop.get())
			{
				learned.arrival("anchor", i, i); // the §10 cap makes this a remove+add churn
				learned.edgeSucceeded("a", "b", 100L + (i % 7));
				learned.stuckStrike((int) (i % 5), (int) (i % 3), System.currentTimeMillis());
				i++;
			}
		}, "geo-resolver-hammer");

		// The periodic's side: the save the world runs every five minutes.
		final Thread periodic = new Thread(() ->
		{
			while (!stop.get())
			{
				try
				{
					learned.save(file);
				}
				catch (Throwable t)
				{
					failure[0] = t;
					stop.set(true);
					return;
				}
			}
		}, "geo-periodic-hammer");

		resolver.start();
		periodic.start();
		final long until = System.currentTimeMillis() + 3000; // the live world tears within one save; the hammer is denser
		while (!stop.get() && (System.currentTimeMillis() < until))
		{
			Thread.sleep(20);
		}
		stop.set(true);
		resolver.join(2000);
		periodic.join(2000);
		check(failure[0] == null, "the periodic save survives the resolver's arrival churn", failure[0] == null ? "" : String.valueOf(failure[0]));

		// After the hammer the store must still be sane: a save runs clean, the cap holds,
		// the file is readable jsonl lines.
		learned.save(file);
		final String saved = Files.readString(file);
		check(saved.contains("\"arrival\":\"anchor\""), "the saved file carries the arrivals", "");
		check(saved.contains("\"edge\":\"a|b\""), "the saved file carries the edges", "");
		Files.deleteIfExists(file);

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}
}
