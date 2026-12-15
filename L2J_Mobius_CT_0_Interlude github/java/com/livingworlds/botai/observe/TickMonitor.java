package com.livingworlds.botai.observe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tick latency and health metrics (§5.5): per-layer ring of microsecond
 * samples with p50/p95/max, budget-overrun and per-bot failure counters.
 * Export: plain text, atomic write (.tmp + move) so a crash never leaves a
 * torn file (the pattern of LivingPopulationStateFiles).
 */
public final class TickMonitor
{
	/** Fixed-size ring per layer: no allocation in the tick path beyond index math. */
	private static final class Ring
	{
		final long[] _micros = new long[1024];
		int _next; // writes are single-threaded per layer tick, but stay safe
		volatile int _size;

		void add(long micros)
		{
			synchronized (this)
			{
				_micros[_next] = micros;
				_next = (_next + 1) % _micros.length;
				_size = Math.min(_size + 1, _micros.length);
			}
		}

		long[] snapshot()
		{
			synchronized (this)
			{
				final long[] copy = new long[_size];
				System.arraycopy(_micros, 0, copy, 0, _size);
				return copy;
			}
		}
	}

	public static final class Stats
	{
		private final int _count;
		private final long _p50Micros;
		private final long _p95Micros;
		private final long _maxMicros;

		Stats(int count, long p50, long p95, long max)
		{
			_count = count;
			_p50Micros = p50;
			_p95Micros = p95;
			_maxMicros = max;
		}

		public int count()
		{
			return _count;
		}

		public long p50Ms()
		{
			return Math.round(_p50Micros / 1000.0);
		}

		public long p95Ms()
		{
			return Math.round(_p95Micros / 1000.0);
		}

		public long maxMs()
		{
			return Math.round(_maxMicros / 1000.0);
		}
	}

	private final Map<String, Ring> _layers = new ConcurrentHashMap<>();
	private final Map<String, AtomicLong> _overruns = new ConcurrentHashMap<>();
	private final Map<Long, AtomicLong> _failures = new ConcurrentHashMap<>();

	/** Record one tick execution. Overrun = micros above the layer budget. */
	public void record(String layer, long micros, long budgetMs)
	{
		_layers.computeIfAbsent(layer, k -> new Ring()).add(micros);
		if (micros > budgetMs * 1000L)
		{
			_overruns.computeIfAbsent(layer, k -> new AtomicLong()).incrementAndGet();
		}
	}

	/** One failed tick of a bot (exception caught by the kernel). */
	public void failure(long botId)
	{
		_failures.computeIfAbsent(botId, k -> new AtomicLong()).incrementAndGet();
	}

	public long failures(long botId)
	{
		final AtomicLong n = _failures.get(botId);
		return n == null ? 0 : n.get();
	}

	public long overruns(String layer)
	{
		final AtomicLong n = _overruns.get(layer);
		return n == null ? 0 : n.get();
	}

	public Stats stats(String layer)
	{
		final Ring ring = _layers.get(layer);
		if (ring == null)
		{
			return new Stats(0, 0, 0, 0);
		}
		final long[] sorted = ring.snapshot();
		java.util.Arrays.sort(sorted);
		final int n = sorted.length;
		if (n == 0)
		{
			return new Stats(0, 0, 0, 0);
		}
		return new Stats(n, sorted[(int) Math.ceil(n * 0.50) - 1], sorted[(int) Math.ceil(n * 0.95) - 1], sorted[n - 1]);
	}

	/** Atomic text export: header + one line per layer. */
	public void writeExport(Path file) throws IOException
	{
		final List<String> lines = new ArrayList<>();
		lines.add("# BotAi tick monitor: count/p50/p95/max in ms");
		for (Map.Entry<String, Ring> e : _layers.entrySet())
		{
			final Stats s = stats(e.getKey());
			lines.add(String.format("%s count=%d p50=%d p95=%d max=%d overruns=%d", e.getKey(), s.count(), s.p50Ms(), s.p95Ms(), s.maxMs(), overruns(e.getKey())));
		}
		final Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
		Files.write(tmp, lines, StandardCharsets.UTF_8);
		Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
	}
}
