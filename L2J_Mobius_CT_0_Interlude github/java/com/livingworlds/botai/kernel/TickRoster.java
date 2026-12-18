package com.livingworlds.botai.kernel;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Keeps the kernel's roster in sync with the world's hot-bot registry
 * (PhantomManager.livingPopulationPhantoms() on the stand): every syncMs,
 * diff the ids and attach/detach. Game-free: the map supplier is injected.
 */
public final class TickRoster implements AutoCloseable
{
	private final Supplier<Map<Long, ? extends Object>> _worldBots;
	private final Function<Long, BotHandle> _handleFactory;
	private final BehaviorKernel _kernel;
	private final ScheduledThreadPoolExecutor _sync;
	private final Set<Long> _known = new HashSet<>();

	public TickRoster(Supplier<Map<Long, ? extends Object>> worldBots, Function<Long, BotHandle> handleFactory, BehaviorKernel kernel, long syncMs)
	{
		_worldBots = worldBots;
		_handleFactory = handleFactory;
		_kernel = kernel;
		_sync = new ScheduledThreadPoolExecutor(1, r ->
		{
			final Thread t = new Thread(r, "BotAI-Roster");
			t.setDaemon(true);
			return t;
		});
		_sync.setRemoveOnCancelPolicy(true);
		// A throwing periodic task is cancelled silently by the executor:
		// sync must never die (Phase 1 lesson: a dead roster = zero ticks).
		_sync.scheduleWithFixedDelay(this::safeSync, syncMs, syncMs, TimeUnit.MILLISECONDS);
	}

	/** Visible for tests: one diff pass. */
	public void sync()
	{
		final Set<Long> current = new HashSet<>(_worldBots.get().keySet());
		for (Long id : current)
		{
			if (!_known.contains(id))
			{
				_kernel.attach(_handleFactory.apply(id));
				_known.add(id);
			}
			else
			{
				_kernel.refreshLod(id);
			}
		}
		final Set<Long> removed = new HashSet<>(_known);
		removed.removeAll(current);
		for (Long id : removed)
		{
			_kernel.detach(id);
			_known.remove(id);
		}
	}

	private static final java.util.logging.Logger LOGGER = java.util.logging.Logger.getLogger(TickRoster.class.getName());
	private int _lastLoggedCount = -1;

	/** sync() that survives anything and reports roster size changes. */
	void safeSync()
	{
		try
		{
			sync();
			if (_known.size() != _lastLoggedCount)
			{
				_lastLoggedCount = _known.size();
				LOGGER.info("BotAi roster: " + _lastLoggedCount + " bot(s) scheduled");
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi roster sync failed: " + t);
		}
	}

	public int known()
	{
		return _known.size();
	}

	@Override
	public void close()
	{
		_sync.shutdownNow();
		for (Long id : _known)
		{
			_kernel.detach(id);
		}
		_known.clear();
	}
}
