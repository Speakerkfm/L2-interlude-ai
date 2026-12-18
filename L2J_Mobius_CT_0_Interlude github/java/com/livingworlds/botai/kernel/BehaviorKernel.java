package com.livingworlds.botai.kernel;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import com.livingworlds.botai.observe.TickMonitor;

/**
 * Sharded tick engine (§5.1): one ScheduledThreadPoolExecutor per shard
 * (threads BotAI-0..N-1), a bot pinned to shard = botId % N. Staggered start
 * ((botId % 40) * period / 40), serialized ticks per bot (busy-skip on top of
 * the executor's own non-overlap guarantee), per-bot exception isolation with
 * suspension after too many consecutive failures, and LOD-driven periods
 * (§5.4: FULL vs IDLE rescheduling).
 *
 * Game-free by design: BotHandle implementations carry the game specifics;
 * the kernel itself is unit-testable in the tests/java main()-harness set.
 */
public final class BehaviorKernel implements AutoCloseable
{
	private static final int STAGGER_BUCKETS = 40;

	private final ScheduledThreadPoolExecutor[] _shards;
	private final TickMonitor _monitor;
	private final long _fullPeriodMs;
	private final long _idlePeriodMs;
	private final long _budgetMs;
	private final int _maxConsecutiveFails;
	private final Map<Long, Registration> _bots = new ConcurrentHashMap<>();
	private volatile boolean _closed;

	private static final class Registration
	{
		final BotHandle bot;
		final AtomicBoolean busy = new AtomicBoolean();
		final AtomicBoolean suspended = new AtomicBoolean();
		volatile ScheduledFuture<?> future;
		volatile boolean attention; // last LOD used for scheduling

		Registration(BotHandle bot)
		{
			this.bot = bot;
		}
	}

	public BehaviorKernel(int shardCount, TickMonitor monitor, long fullPeriodMs, long idlePeriodMs, long budgetMs, int maxConsecutiveFails)
	{
		_monitor = monitor;
		_fullPeriodMs = Math.max(1L, fullPeriodMs);
		_idlePeriodMs = Math.max(_fullPeriodMs, idlePeriodMs);
		_budgetMs = budgetMs;
		_maxConsecutiveFails = maxConsecutiveFails;
		_shards = new ScheduledThreadPoolExecutor[shardCount];
		for (int i = 0; i < shardCount; i++)
		{
			final int shardIndex = i;
			final ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, r ->
			{
				final Thread t = new Thread(r, "BotAI-" + shardIndex);
				t.setDaemon(true);
				return t;
			});
			executor.setRemoveOnCancelPolicy(true);
			_shards[i] = executor;
		}
	}

	/** Test convenience: budget and fail-cap from BotAiConfig defaults. */
	public BehaviorKernel(int shardCount, TickMonitor monitor, long fullPeriodMs, long idlePeriodMs)
	{
		this(shardCount, monitor, fullPeriodMs, idlePeriodMs, com.livingworlds.botai.config.BotAiConfig.L0_BUDGET_MS,
			com.livingworlds.botai.config.BotAiConfig.MAX_CONSECUTIVE_FAILS);
	}

	/** Production constructor: values from BotAiConfig (§5.1/§5.2/E.1). */
	public BehaviorKernel(TickMonitor monitor)
	{
		this(com.livingworlds.botai.config.BotAiConfig.SHARD_COUNT, monitor, com.livingworlds.botai.config.BotAiConfig.L0_PERIOD_MS,
			com.livingworlds.botai.config.BotAiConfig.L0_IDLE_PERIOD_MS, com.livingworlds.botai.config.BotAiConfig.L0_BUDGET_MS,
			com.livingworlds.botai.config.BotAiConfig.MAX_CONSECUTIVE_FAILS);
	}

	public void attach(BotHandle bot)
	{
		if (_closed)
		{
			return;
		}
		final Registration reg = new Registration(bot);
		final Registration prev = _bots.putIfAbsent(bot.botId(), reg);
		if (prev != null)
		{
			return; // already scheduled: idempotent attach
		}
		schedule(reg);
	}

	public void detach(long botId)
	{
		final Registration reg = _bots.remove(botId);
		if (reg != null)
		{
			cancel(reg);
		}
	}

	/** Reschedule a bot whose LOD changed (FULL <-> IDLE). Cheap no-op otherwise. */
	public void refreshLod(long botId)
	{
		final Registration reg = _bots.get(botId);
		if ((reg != null) && (reg.attention != reg.bot.inAttention()))
		{
			synchronized (reg)
			{
				if ((reg.future != null) && (reg.attention != reg.bot.inAttention()))
				{
					cancel(reg);
					schedule(reg);
				}
			}
		}
	}

	public int activeBots()
	{
		return _bots.size();
	}

	private void schedule(Registration reg)
	{
		final boolean attention = reg.bot.inAttention();
		final long period = attention ? _fullPeriodMs : _idlePeriodMs;
		final long offset = (reg.bot.botId() % STAGGER_BUCKETS) * (period / STAGGER_BUCKETS);
		reg.attention = attention;
		final String layer = "L0";
		final TickContext ctx = new TickContext(layer, period, _budgetMs);
		reg.future = shard(reg.bot).scheduleAtFixedRate(() -> safeTick(reg, ctx, layer), offset, period, TimeUnit.MILLISECONDS);
	}

	private void cancel(Registration reg)
	{
		final ScheduledFuture<?> f = reg.future;
		if (f != null)
		{
			f.cancel(false);
			reg.future = null;
		}
	}

	private ScheduledThreadPoolExecutor shard(BotHandle bot)
	{
		return _shards[(int) Math.floorMod(bot.botId(), _shards.length)];
	}

	private void safeTick(Registration reg, TickContext ctx, String layer)
	{
		if (_closed || reg.suspended.get())
		{
			return;
		}
		if (!reg.busy.compareAndSet(false, true))
		{
			return; // a previous tick of this bot is still running: skip (§5.1)
		}
		try
		{
			final long start = System.nanoTime();
			reg.bot.tick(ctx);
			final long micros = (System.nanoTime() - start) / 1000L;
			_monitor.record(layer, micros, _budgetMs);
		}
		catch (Throwable t)
		{
			_monitor.record(layer, _budgetMs * 1000L + 1, _budgetMs); // counts as overrun too
			_monitor.failure(reg.bot.botId());
			if (_monitor.failures(reg.bot.botId()) >= _maxConsecutiveFails)
			{
				reg.suspended.set(true);
				cancel(reg);
			}
		}
		finally
		{
			reg.busy.set(false);
		}
	}

	@Override
	public void close()
	{
		_closed = true;
		for (ScheduledThreadPoolExecutor executor : _shards)
		{
			executor.shutdownNow();
		}
		for (Registration reg : _bots.values())
		{
			cancel(reg);
		}
		_bots.clear();
	}
}
