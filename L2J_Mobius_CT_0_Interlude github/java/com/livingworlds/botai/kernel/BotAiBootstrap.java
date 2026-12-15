package com.livingworlds.botai.kernel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.handler.ItemHandler;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;

import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.layers.CombatAction;
import com.livingworlds.botai.layers.CombatState;
import com.livingworlds.botai.layers.CombatStimulus;
import com.livingworlds.botai.layers.Discipline;
import com.livingworlds.botai.layers.FocusBus;
import com.livingworlds.botai.layers.HostilityReason;
import com.livingworlds.botai.layers.L0CombatFsm;
import com.livingworlds.botai.layers.L1TargetScoring;
import com.livingworlds.botai.layers.TargetFacts;
import com.livingworlds.botai.layers.SelfTestScripts;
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
	private static L0CombatFsm _l0;
	private static FocusBus _focusBus;
	private static ScheduledThreadPoolExecutor _selfTest;
	private static final java.util.concurrent.atomic.AtomicLong ASSIST_TOTAL = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong ASSIST_FOCUS = new java.util.concurrent.atomic.AtomicLong();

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
		_l0 = new L0CombatFsm();
		_focusBus = new FocusBus();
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
			final long total = ASSIST_TOTAL.get();
			if (total > 0)
			{
				LOGGER.info("BotAi assist: share=" + (ASSIST_FOCUS.get() / (double) total) + "/" + total);
			}
		}, 60, 60, TimeUnit.SECONDS);
		LOGGER.info("BotAi: enabled (" + BotAiConfig.SHARD_COUNT + " shards, L0 " + BotAiConfig.L0_PERIOD_MS + "/" + BotAiConfig.L0_IDLE_PERIOD_MS + " ms)");
		if (BotAiConfig.SELF_TEST)
		{
			startSelfTest();
		}
	}

	/**
	 * Dev-stand only (Wi 1.2 AC4): walks scripted stimuli through a private FSM
	 * for the first SELF_TEST_BOTS materialized bots and logs every transition.
	 * With selftest on, the adapter tick stays dormant so one driver owns the
	 * evidence. A throwing task would be cancelled silently by the executor —
	 * same lesson as the roster: never die.
	 */
	private static void startSelfTest()
	{
		final L0CombatFsm fsm = new L0CombatFsm();
		final AtomicLong tick = new AtomicLong();
		_selfTest = new ScheduledThreadPoolExecutor(1, r ->
		{
			final Thread t = new Thread(r, "BotAi-SelfTest");
			t.setDaemon(true);
			return t;
		});
		_selfTest.setRemoveOnCancelPolicy(true);
		_selfTest.scheduleWithFixedDelay(() ->
		{
			try
			{
				final long n = tick.getAndIncrement();
				int driven = 0;
				for (Map.Entry<Long, Player> e : hotBots().entrySet())
				{
					if (driven++ >= BotAiConfig.SELF_TEST_BOTS)
					{
						break;
					}
					final Player bot = e.getValue();
					final List<CombatStimulus> script = SelfTestScripts.SCRIPTS.get(SelfTestScripts.scriptFor(e.getKey()));
					final CombatStimulus stimulus = script.get((int) (n % script.size()));
					final CombatState before = fsm.stateOf(e.getKey());
					final L0CombatFsm.Transition t = fsm.step(e.getKey(), stimulus);
					LOGGER.info("BotAi FSM selftest bot=" + bot.getName() + " " + before + " -> " + t.state() + " actions=" + t.actions());
				}
			}
			catch (Throwable th)
			{
				LOGGER.warning("BotAi selftest tick failed: " + th);
			}
		}, 15, 5, TimeUnit.SECONDS);
		LOGGER.info("BotAi: FSM selftest on (" + BotAiConfig.SELF_TEST_BOTS + " bots, " + SelfTestScripts.SCRIPTS.size() + " scripts)");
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
		if (_selfTest != null)
		{
			_selfTest.shutdownNow();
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
		private long _l1LastMs;
		private long _l1Tick;
		private volatile TargetFacts _bestTarget;
		private volatile long _intendedTargetId;
		private volatile boolean _focusAdopted;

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
			final Player player = hotBots().get(_id);
			if (player == null)
			{
				_l0.forget(_id); // detached: a later re-attach restarts clean
				return;
			}
			if (BotAiConfig.SELF_TEST || !player.isOnline())
			{
				return; // selftest owns the FSM evidence; Wi 1.1 proved scheduling alone
			}
			final long now = System.currentTimeMillis();
			if (now - _l1LastMs >= BotAiConfig.L1_PERIOD_MS)
			{
				_l1LastMs = now;
				_l1Tick++;
				rescanTarget(player); // L1 (Wi 1.3) + focus protocol (Wi 1.4)
			}
			final L0CombatFsm.Transition t = _l0.step(_id, buildStimulus(player));
			execute(player, t);
		}

		/**
		 * L1 target scan (Wi 1.3, §4.3): knownlist-only candidates, legality
		 * filter, utility pick. Hot-wired sources: engine clan war
		 * (Clan.isAtWarWith) and PvP flag/karma. GRUDGE and SPOT_CONTEST live in
		 * the cold-side structures keyed by ColdBot rows — wiring them needs the
		 * party/assist context of Wi 1.4 (deviation note in the Wi spec); AMBUSH
		 * arrives with traits (Phase 2).
		 */
		private void rescanTarget(Player player)
		{
			final List<TargetFacts> candidates = BotAiConfig.ASSIST_SELF_TEST ? syntheticCandidates(_id) : realCandidates(player);
			final TargetFacts best = L1TargetScoring.pickBest(candidates.stream(), L1TargetScoring.fromConfig(), BotAiConfig.MIN_PVP_LEVEL, BotAiConfig.ATTENTION_RADIUS).orElse(null);
			_bestTarget = best;
			applyFocusProtocol(player, best);
			if (L1_LOGGED.compareAndSet(false, true))
			{
				LOGGER.info("BotAi L1: first scan ok (bot=" + player.getName() + ", candidates=" + candidates.size() + ", best=" + (best == null ? "none" : best.targetId()) + ")");
			}
		}

		private List<TargetFacts> realCandidates(Player player)
		{
			final long leaderTargetId = leaderTargetObjectId(player);
			final List<TargetFacts> candidates = new ArrayList<>();
			World.getInstance().forEachVisibleObjectInRange(player, Player.class, BotAiConfig.ATTENTION_RADIUS, p ->
			{
				if ((p == player) || !p.isOnline() || inSameParty(player, p))
				{
					return;
				}
				candidates.add(new TargetFacts(p.getObjectId(), p.getLevel(), gearTierOf(p), classWeightOf(p), (int) player.calculateDistance2D(p), pct(p.getCurrentHp(), p.getMaxHp()), hostilityOf(player, p), false, p.getObjectId() == leaderTargetId, false));
			});
			return candidates;
		}

		/**
		 * §12.2: the leader publishes its pick to the {@link FocusBus}; a member
		 * adopts the call with probability {@code discipline}. Adoption sets the
		 * L0 stimulus's focus flag and retargets the intended attack; a member
		 * that ignores the call fights its own L1 pick.
		 */
		private void applyFocusProtocol(Player player, TargetFacts ownBest)
		{
			_focusAdopted = false;
			_intendedTargetId = (ownBest != null) ? ownBest.targetId() : 0;
			final long partyKey = partyKeyOf(player, _id);
			if (partyKey == 0)
			{
				return; // party-less bots have no one to obey
			}
			final boolean isLeader = BotAiConfig.ASSIST_SELF_TEST ? (_id % 3) == 0 : (player.getParty() != null) && (player.getParty().getLeader() == player);
			if (isLeader && (ownBest != null))
			{
				_focusBus.publish(partyKey, _id, ownBest.targetId(), BotAiConfig.FOCUS_TTL_MS);
			}
			final FocusBus.Focus call = _focusBus.current(partyKey);
			if ((call == null) || (call.leaderId() == _id))
			{
				return;
			}
			if (Discipline.follows(_id, _l1Tick, BotAiConfig.DISCIPLINE_DEFAULT))
			{
				_focusAdopted = true;
				_intendedTargetId = call.targetObjectId();
			}
		}

		/**
		 * Dev-stand assist smoke (Wi 1.4 AC4): deterministic synthetic parties
		 * (key = 1_000_000 + botId%7, leader when botId%3==0) fighting a
		 * synthetic pair — the far heavy target (the leader's threat-based pick)
		 * and the near wounded one (a member's own greedy pick). Perception is
		 * synthetic; FocusBus/Discipline/FSM/executor are the real pipeline.
		 */
		private static List<TargetFacts> syntheticCandidates(long botId)
		{
			final long partyKey = 1_000_000 + Math.floorMod(botId, 7);
			final long farHeavy = 900_000 + partyKey;
			final long nearWounded = 950_000 + partyKey;
			final List<TargetFacts> candidates = new ArrayList<>();
			candidates.add(TargetFacts.builder().targetId(nearWounded).level(45).gearTier(2).classWeight(0.5).distance(150).hpPct(25).hostility(HostilityReason.FLAGGED_PK).build());
			if ((botId % 3) == 0)
			{
				candidates.add(TargetFacts.builder().targetId(farHeavy).level(60).gearTier(3).classWeight(0.9).distance(400).hpPct(85).hostility(HostilityReason.FLAGGED_PK).build());
			}
			return candidates;
		}

		private static long partyKeyOf(Player player, long botId)
		{
			if (BotAiConfig.ASSIST_SELF_TEST)
			{
				return 1_000_000 + Math.floorMod(botId, 7);
			}
			final Party party = player.getParty();
			return (party != null) && (party.getLeader() != null) ? party.getLeader().getObjectId() : 0;
		}

		private static HostilityReason hostilityOf(Player self, Player other)
		{
			if ((other.getPvpFlag() > 0) || (other.getKarma() > 0))
			{
				return HostilityReason.FLAGGED_PK;
			}
			if ((self.getClan() != null) && (other.getClan() != null) && self.getClan().isAtWarWith(other.getClan()))
			{
				return HostilityReason.CLAN_WAR;
			}
			return HostilityReason.NONE;
		}

		private static long leaderTargetObjectId(Player player)
		{
			final Party party = player.getParty();
			final Player leader = (party != null) ? party.getLeader() : player;
			final var target = (leader != null) ? leader.getTarget() : null;
			return (target != null) ? target.getObjectId() : 0;
		}

		private static boolean inSameParty(Player a, Player b)
		{
			return (a.getParty() != null) && (a.getParty() == b.getParty());
		}

		/** Gear proxy until Wi 1.4 roles: one tier per ~20 levels (documented approximation). */
		private static int gearTierOf(Player p)
		{
			return Math.max(0, Math.min(4, p.getLevel() / 20));
		}

		private static double classWeightOf(Player p)
		{
			if (HEALER_CLASS_IDS.contains(p.getBaseClass()))
			{
				return 1.0; // healers are prime targets
			}
			if (ARCHER_CLASS_IDS.contains(p.getBaseClass()))
			{
				return 0.9;
			}
			return p.isMageClass() ? 0.8 : 0.5;
		}

		/** Distills the Player/Party world into the FSM's plain stimulus. */
		private CombatStimulus buildStimulus(Player player)
		{
			final CombatStimulus.Builder b = CombatStimulus.builder()
				.isDead(player.isDead())
				.selfHpPct(pct(player.getCurrentHp(), player.getMaxHp()))
				.selfMpPct(pct(player.getCurrentMp(), player.getMaxMp()))
				.isArcher(ARCHER_CLASS_IDS.contains(player.getBaseClass()))
				.isHealer(HEALER_CLASS_IDS.contains(player.getBaseClass()))
				.hostileNearby(_bestTarget != null)
				.hostileDistance(_bestTarget != null ? _bestTarget.distance() : 9999)
				.focusTargetPresent(_focusAdopted || (_bestTarget != null && _bestTarget.focus()));
			// Hostility comes from the L1 scan above (Wi 1.3); focus from the
			// assist protocol (Wi 1.4): adoption flag or L1 leader-target match.
			final Party party = player.getParty();
			if (party != null)
			{
				int lowest = 100;
				int alive = 0;
				for (Player member : party.getMembers())
				{
					if ((member != null) && !member.isDead())
					{
						alive++;
						lowest = Math.min(lowest, pct(member.getCurrentHp(), member.getMaxHp()));
					}
				}
				b.partyLowestHpPct(lowest).partyAliveCount(alive);
			}
			else
			{
				b.partyLowestHpPct(pct(player.getCurrentHp(), player.getMaxHp())).partyAliveCount(player.isDead() ? 0 : 1);
			}
			return b.build();
		}

		/** Maps FSM actions onto existing engine paths; un-wired casts are Wi 1.4. */
		private void execute(Player player, L0CombatFsm.Transition t)
		{
			for (CombatAction action : t.actions())
			{
				switch (action)
				{
					case MOVE_AWAY:
					case MOVE_TO_SAFE:
						moveAwayFromNearestHostile(player);
						break;
					case USE_HP_POTION:
						drinkPotion(player, HP_POTION_IDS);
						break;
					case USE_MP_POTION:
						drinkPotion(player, MP_POTION_IDS);
						break;
					case ATTACK_TARGET:
					case ASSIST_FOCUS:
						attackIntended(player);
						break;
					case HEAL_LOWEST:
					case RESPAWN_RUN:
						// Casts stay with the phantom combat engine's PlayState cycle
						// (its owner is the build); respawn stays with living-pop's flow.
						LOGGER.fine("BotAi L0 defers " + action + " for " + player.getName());
						break;
					default:
						break; // NONE
				}
			}
		}

		private void moveAwayFromNearestHostile(Player player)
		{
			// Nearest other player outside our party; L1 (Wi 1.3) replaces this
			// scan with the legality-filtered target. Dormant on the dev stand.
			final Player[] nearest =
			{
				null
			};
			final int[] best =
			{
				Integer.MAX_VALUE
			};
			World.getInstance().forEachVisibleObjectInRange(player, Player.class, BotAiConfig.ATTENTION_RADIUS, p ->
			{
				if ((p != player) && (p.getClient() != null) && ((player.getParty() == null) || (player.getParty().getMembers() == null) || !player.getParty().getMembers().contains(p)))
				{
					final int d = (int) player.calculateDistance2D(p);
					if (d < best[0])
					{
						best[0] = d;
						nearest[0] = p;
					}
				}
			});
			final Player hostile = nearest[0];
			if (hostile == null)
			{
				return;
			}
			final int dx = player.getX() - hostile.getX();
			final int dy = player.getY() - hostile.getY();
			final int run = BotAiConfig.KITE_SAFE_RANGE - best[0];
			if ((dx == 0) && (dy == 0))
			{
				return;
			}
			final int len = (int) Math.sqrt((dx * (long) dx) + (dy * (long) dy)) | 1; // |1: no zero length
			player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, new Location(player.getX() + ((dx * run) / len), player.getY() + ((dy * run) / len), player.getZ())));
		}

		/**
		 * §12.2 focus fire: count the attack decision against the party's focus
		 * (share evidence), then attack through the engine's own AI — the same
		 * path buddy bots use; in the assist smoke the synthetic ids resolve to
		 * no Player, so only the counters move.
		 */
		private void attackIntended(Player player)
		{
			final long partyKey = partyKeyOf(player, _id);
			final FocusBus.Focus call = (partyKey != 0) ? _focusBus.current(partyKey) : null;
			if (call != null)
			{
				ASSIST_TOTAL.incrementAndGet();
				if (_intendedTargetId == call.targetObjectId())
				{
					ASSIST_FOCUS.incrementAndGet();
				}
			}
			if (!BotAiConfig.ASSIST_SELF_TEST)
			{
				final Player target = (_intendedTargetId != 0) ? World.getInstance().getPlayer((int) _intendedTargetId) : null;
				if ((target != null) && target.isSpawned() && !target.isDead())
				{
					player.getAI().setIntention(Intention.ATTACK, target);
				}
			}
		}

		/** Same item-handler path the build's own party support uses (map §8). */
		private void drinkPotion(Player player, int[] itemIds)
		{
			for (int id : itemIds)
			{
				final Item potion = player.getInventory().getItemByItemId(id);
				if ((potion == null) || (potion.getCount() <= 0) || (potion.getEtcItem() == null) || !player.getInventory().canManipulateWithItemId(id))
				{
					continue;
				}
				final var handler = ItemHandler.getInstance().getHandler(potion.getEtcItem());
				if ((handler != null) && potion.getTemplate().checkCondition(player, player, false) && (player.getItemRemainingReuseTime(potion.getObjectId()) <= 0))
				{
					if (handler.onItemUse(player, potion, false) && (potion.getReuseDelay() > 0))
					{
						player.addTimeStampItem(potion, potion.getReuseDelay());
					}
					return;
				}
			}
		}

		private static int pct(double current, double max)
		{
			return (max <= 0) ? 100 : (int) Math.round((current * 100.0) / max);
		}
	}

	/** One INFO line for the whole server: proves the L1 scan ran (Wi 1.3 AC3) without per-tick spam. */
	private static final java.util.concurrent.atomic.AtomicBoolean L1_LOGGED = new java.util.concurrent.atomic.AtomicBoolean();
	private static final java.util.Set<Integer> ARCHER_CLASS_IDS = java.util.Set.of(8, 23, 35); // Hawkeye, Silver Ranger, Phantom Ranger
	private static final java.util.Set<Integer> HEALER_CLASS_IDS = java.util.Set.of(15, 16, 17, 29, 30, 43, 44); // Cleric line, Shillien Oracle line, Oracle line
	private static final int[] HP_POTION_IDS =
	{
		1539, 1061, 1060
	}; // Greater Healing, Healing, Lesser Healing
	private static final int[] MP_POTION_IDS =
	{
		728, 726
	}; // Mana Potion, Lesser
}
