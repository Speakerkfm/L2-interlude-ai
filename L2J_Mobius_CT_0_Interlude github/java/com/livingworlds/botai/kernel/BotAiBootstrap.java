package com.livingworlds.botai.kernel;

import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.managers.PhantomManager;

import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.observe.TickMonitor;

/**
 * Stand wiring of the BehaviorKernel (Wi 1.1): hot living-population bots are
 * ticked when botAiEnabled=True; nothing at all is created when it is False
 * (stock behavior, map §0 Phase 0 decision). One call from GameServer next to
 * PhantomManager.getInstance() (the map's manager bootstrap pattern).
 *
 * The tick body of Wi 1.1 is intentionally empty of game behavior: the L0 FSM
 * arrives in Wi 1.2 as the real BotTick implementation. What this Wi proves is
 * scheduling, isolation and monitoring on real bots.
 */
public final class BotAiBootstrap
{
	private static final Logger LOGGER = Logger.getLogger(BotAiBootstrap.class.getName());

	private static BehaviorKernel _kernel;
	private static TickRoster _roster;
	private static TickMonitor _monitor;
	private static ScheduledThreadPoolExecutor _exporter;

	private BotAiBootstrap()
	{
	}

	public static synchronized void init()
	{
		if (!BotAiConfig.BOT_AI_ENABLED)
		{
			LOGGER.info("BotAi: disabled (botAiEnabled=False in Custom/BotAi.ini)");
			return;
		}
		_monitor = new TickMonitor();
		_kernel = new BehaviorKernel(_monitor);
		_roster = new TickRoster(BotAiBootstrap::hotBots, LivingBotAdapter::new, _kernel, 5000L);
		final java.nio.file.Path export = java.nio.file.Path.of("log", "BotAi-ticks.txt");
		_exporter = new ScheduledThreadPoolExecutor(1, r ->
		{
			final Thread t = new Thread(r, "BotAi-Export");
			t.setDaemon(true);
			return t;
		});
		_exporter.setRemoveOnCancelPolicy(true);
		_exporter.scheduleWithFixedDelay(() ->
		{
			try
			{
				_monitor.writeExport(export);
			}
			catch (Exception e)
			{
				LOGGER.warning("BotAi: tick export failed: " + e.getMessage());
			}
		}, 30, 30, TimeUnit.SECONDS);
		LOGGER.info("BotAi: enabled (" + BotAiConfig.SHARD_COUNT + " shards, L0 " + BotAiConfig.L0_PERIOD_MS + "/" + BotAiConfig.L0_IDLE_PERIOD_MS + " ms)");
	}

	public static synchronized void shutdown()
	{
		if (_roster != null)
		{
			_roster.close();
		}
		if (_kernel != null)
		{
			_kernel.close();
		}
		if (_exporter != null)
		{
			_exporter.shutdownNow();
		}
	}

	private static Map<Long, Player> hotBots()
	{
		return PhantomManager.getInstance().livingPopulationPhantoms();
	}

	/** BotHandle over a hot living bot. Wi 1.2 replaces the tick body. */
	static final class LivingBotAdapter implements BotHandle
	{
		private final long _id;

		LivingBotAdapter(long livingBotId)
		{
			_id = livingBotId;
		}

		@Override
		public long botId()
		{
			return _id;
		}

		@Override
		public boolean inAttention()
		{
			final Player player = hotBots().get(_id);
			if (player == null)
			{
				return false;
			}
			// FULL when a live (non-phantom) player is within the attention radius (§5.4).
			final boolean[] full =
			{
				false
			};
			World.getInstance().forEachVisibleObjectInRange(player, Player.class, BotAiConfig.ATTENTION_RADIUS, p ->
			{
				if ((p.getClient() != null) && !PhantomManager.getInstance().isPhantom(p))
				{
					full[0] = true;
				}
			});
			return full[0];
		}

		@Override
		public void tick(TickContext ctx)
		{
			// Wi 1.2+: L0 FSM. Wi 1.1 proves scheduling/monitoring only.
		}
	}
}
