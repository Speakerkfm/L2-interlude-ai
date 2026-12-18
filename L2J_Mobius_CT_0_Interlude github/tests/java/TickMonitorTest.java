/*
 * Wi [PHASE-1.1] TickMonitor acceptance harness (ATDD, §0.2 / Прил. G.2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Checks (spec docs/specs/phase-1/kernel-core.md AC3):
 *  - p50/p95/max computed correctly on a known sample;
 *  - overruns/failures counters;
 *  - export file is written atomically (.tmp + rename) with a parseable line.
 */
public class TickMonitorTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			System.out.println("FAIL " + name + ": " + detail);
			_failures++;
		}
	}

	public static void main(String[] args) throws Exception
	{
		final com.livingworlds.botai.observe.TickMonitor monitor = new com.livingworlds.botai.observe.TickMonitor();

		// known sample: 1..100 ms (in microseconds)
		for (int ms = 1; ms <= 100; ms++)
		{
			monitor.record("L0", ms * 1000L, 5);
		}
		final com.livingworlds.botai.observe.TickMonitor.Stats s = monitor.stats("L0");
		check("count", s.count() == 100, "count " + s.count());
		check("p50", s.p50Ms() == 50 || s.p50Ms() == 51, "p50 " + s.p50Ms());
		check("p95", s.p95Ms() >= 94 && s.p95Ms() <= 96, "p95 " + s.p95Ms());
		check("max", s.maxMs() == 100, "max " + s.maxMs());
		// samples 6..100 ms exceed the 5 ms budget
		check("overruns", monitor.overruns("L0") == 95, "overruns " + monitor.overruns("L0"));

		monitor.failure(42);
		monitor.failure(42);
		monitor.failure(43);
		check("failures", monitor.failures(42) == 2 && monitor.failures(43) == 1 && monitor.failures(44) == 0,
			"failures 42=" + monitor.failures(42) + " 43=" + monitor.failures(43) + " 44=" + monitor.failures(44));

		// export: atomic write into a temp dir, file parses back
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("tickmonitor");
		final java.nio.file.Path file = dir.resolve("BotAi-ticks.txt");
		monitor.writeExport(file);
		boolean atomicTmpGone = !java.nio.file.Files.exists(dir.resolve("BotAi-ticks.txt.tmp"));
		check("export-atomic", atomicTmpGone, "leftover .tmp file");
		final java.util.List<String> lines = java.nio.file.Files.readAllLines(file);
		boolean hasHeader = false;
		boolean hasL0 = false;
		for (String line : lines)
		{
			if (line.startsWith("#"))
			{
				hasHeader = true;
			}
			if (line.startsWith("L0 "))
			{
				hasL0 = true;
			}
		}
		check("export-content", hasHeader && hasL0, "lines " + lines);
		java.nio.file.Files.walk(dir).sorted(java.util.Comparator.reverseOrder()).forEach(p -> p.toFile().delete());

		if (_failures == 0)
		{
			System.out.println("TickMonitorTest passed");
			return;
		}
		System.out.println("TickMonitorTest FAILED: " + _failures + " check(s)");
		System.exit(1);
	}
}
