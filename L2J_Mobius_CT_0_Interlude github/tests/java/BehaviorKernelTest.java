/*
 * Wi [PHASE-1.1] kernel-core acceptance harness (ATDD, §0.2 / Прил. G.2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Game-free: BehaviorKernel schedules BotHandle implementations; the
 * Player-backed adapter is stand-only and not compiled here.
 *
 * Checks (spec docs/specs/phase-1/kernel-core.md AC2):
 *  - shard affinity: bot ticks always on thread BotAI-{id % shardCount};
 *  - stagger: first ticks of a cohort spread over a visible window;
 *  - busy-skip: a tick longer than the period never overlaps itself;
 *  - isolation: a throwing bot does not kill its shard; failures counted;
 *    after maxConsecutiveFails the bot is suspended (failures stop growing);
 *  - overrun: ticks above the layer budget are counted;
 *  - shutdown: all threads stop.
 */
public class BehaviorKernelTest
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

	/** Records thread names / times; can throw or sleep to order behaviors. */
	static final class Probe implements com.livingworlds.botai.kernel.BotHandle
	{
		final long _id;
		final java.util.function.LongSupplier _sleepMs;
		final boolean _throwing;
		final boolean _attention;
		final java.util.List<String> _threads = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
	final java.util.List<Long> _firstTickAt = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		final java.util.concurrent.atomic.AtomicInteger _concurrent = new java.util.concurrent.atomic.AtomicInteger();
		final java.util.concurrent.atomic.AtomicInteger _maxConcurrent = new java.util.concurrent.atomic.AtomicInteger();
		final java.util.concurrent.atomic.AtomicInteger _ticks = new java.util.concurrent.atomic.AtomicInteger();

		Probe(long id, java.util.function.LongSupplier sleepMs, boolean throwing, boolean attention)
		{
			_id = id;
			_sleepMs = sleepMs;
			_throwing = throwing;
			_attention = attention;
		}

		@Override
		public long botId()
		{
			return _id;
		}

		@Override
		public boolean inAttention()
		{
			return _attention;
		}

		@Override
		public void tick(com.livingworlds.botai.kernel.TickContext ctx) throws Exception
		{
			int now = _concurrent.incrementAndGet();
			_maxConcurrent.accumulateAndGet(now, Math::max);
			try
			{
				_threads.add(Thread.currentThread().getName());
				_ticks.incrementAndGet();
				if (_firstTickAt.isEmpty())
				{
					_firstTickAt.add(System.nanoTime());
				}
				long sleep = _sleepMs.getAsLong();
				if (sleep > 0)
				{
					Thread.sleep(sleep);
				}
				if (_throwing)
				{
					throw new IllegalStateException("probe failure for bot " + _id);
				}
			}
			finally
			{
				_concurrent.decrementAndGet();
			}
		}
	}

	public static void main(String[] args) throws Exception
	{
		final int shards = 4;
		final int period = 40; // ms, FULL period for this test (fast clock)
		final int idlePeriod = 80;
		final com.livingworlds.botai.observe.TickMonitor monitor = new com.livingworlds.botai.observe.TickMonitor();
		try (com.livingworlds.botai.kernel.BehaviorKernel kernel = new com.livingworlds.botai.kernel.BehaviorKernel(shards, monitor, period, idlePeriod))
		{
			// --- affinity + stagger + isolation + busy-skip -------------------------
			final java.util.List<Probe> cohort = new java.util.ArrayList<>();
			for (long id = 0; id < 60; id++)
			{
				final Probe p = new Probe(id, () -> 0L, false, true);
				cohort.add(p);
				kernel.attach(p);
			}
			final Probe slow = new Probe(100, () -> 120L, false, true); // 120 ms tick vs 40 ms period
			final Probe bad = new Probe(101, () -> 0L, true, true);
			kernel.attach(slow);
			kernel.attach(bad);
			Thread.sleep(1500);

			// affinity: every tick ran on the shard thread of this bot
			for (Probe p : cohort)
			{
				String want = "BotAI-" + (p.botId() % shards);
				boolean allOk = true;
				synchronized (p._threads)
				{
					for (String t : p._threads)
					{
						if (!t.equals(want))
						{
							allOk = false;
							break;
						}
					}
				}
				check("affinity-" + p.botId(), allOk && !p._threads.isEmpty(), "want " + want + " got " + p._threads);
			}

			// stagger: first-tick times of the cohort spread over >= 20 ms
			// (offset = (id % 40) * period / 40 = (id % 40) ms here)
			long min = Long.MAX_VALUE;
			long max = Long.MIN_VALUE;
			for (Probe p : cohort)
			{
				final long t = p._firstTickAt.get(0);
				min = Math.min(min, t);
				max = Math.max(max, t);
			}
			check("stagger", (max - min) >= 20_000_000L, "spread " + ((max - min) / 1_000_000L) + " ms");

			// busy-skip: long tick never overlaps itself, and missed periods are skipped
			check("busy-skip", slow._maxConcurrent.get() == 1, "max concurrent " + slow._maxConcurrent.get());
			check("busy-skip-count", slow._ticks.get() <= 1500 / 120 + 2, "ticks " + slow._ticks.get() + " in 1500 ms with 120 ms ticks");

			// isolation: cohort kept ticking while `bad` threw every tick
			boolean cohortAlive = true;
			for (Probe p : cohort)
			{
				if (p._ticks.get() < 5)
				{
					cohortAlive = false;
					break;
				}
			}
			check("isolation", cohortAlive, "cohort bots starved by throwing neighbor");

			// suspension: exactly maxConsecutiveFails recorded, then the bot stops
			final long maxFails = com.livingworlds.botai.config.BotAiConfig.MAX_CONSECUTIVE_FAILS;
			final long f1 = monitor.failures(bad.botId());
			check("failures-counted", f1 == maxFails, "failures " + f1 + " (expected exactly " + maxFails + " after suspend)");
			check("suspended-ticks", bad._ticks.get() <= maxFails + 2, "ticks " + bad._ticks.get() + " after suspend");
			Thread.sleep(300);
			final long f2 = monitor.failures(bad.botId());
			check("suspended", f2 == f1, "failures grew past suspend: " + f1 + " -> " + f2);

			// overrun: slow bot's ticks exceeded the L0 budget (5 ms default)
			check("overrun", monitor.overruns("L0") >= slow._ticks.get() / 2, "overruns " + monitor.overruns("L0") + " for " + slow._ticks.get() + " slow ticks");
		}

		// shutdown: threads gone (daemon threads may take a moment after shutdownNow)
		boolean botAiThreadAlive = true;
		for (int i = 0; i < 40; i++)
		{
			botAiThreadAlive = false;
			for (Thread t : Thread.getAllStackTraces().keySet())
			{
				if (t.isAlive() && t.getName().startsWith("BotAI-"))
				{
					botAiThreadAlive = true;
					break;
				}
			}
			if (!botAiThreadAlive)
			{
				break;
			}
			Thread.sleep(50);
		}
		check("shutdown", !botAiThreadAlive, "BotAI threads still alive after close()");

		if (_failures == 0)
		{
			System.out.println("BehaviorKernelTest passed");
			return;
		}
		System.out.println("BehaviorKernelTest FAILED: " + _failures + " check(s)");
		System.exit(1);
	}
}
