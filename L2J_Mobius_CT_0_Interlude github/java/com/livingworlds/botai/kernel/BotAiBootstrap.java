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
import com.livingworlds.botai.events.BotEventType;
import com.livingworlds.botai.layers.Discipline;
import com.livingworlds.botai.layers.FocusBus;
import com.livingworlds.botai.layers.HostilityReason;
import com.livingworlds.botai.layers.L0CombatFsm;
import com.livingworlds.botai.layers.L1TargetScoring;
import com.livingworlds.botai.layers.EngageJitter;
import com.livingworlds.botai.layers.Pursuit;
import com.livingworlds.botai.layers.RetreatSignal;
import com.livingworlds.botai.layers.SafePoint;
import com.livingworlds.botai.layers.TargetFacts;
import com.livingworlds.botai.layers.SelfTestScripts;
import com.livingworlds.botai.observe.TickMonitor;
import com.livingworlds.botai.persistence.BotProfile;
import com.livingworlds.botai.persistence.BotProfileDao;
import com.livingworlds.botai.persistence.ProfileService;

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
	/** Wi 2.1: profiles on the server DB pool; null until init() (game-free tests never touch it). */
	private static ProfileService _profiles;
	/** Wi 2.3: grudge bookkeeping; null without DB. */
	private static com.livingworlds.botai.mind.GrudgeService _grudges;
	private static ScheduledThreadPoolExecutor _exporter;
	private static L0CombatFsm _l0;
	private static FocusBus _focusBus;
	private static com.livingworlds.botai.events.BotEventBus _events;
	private static java.io.BufferedWriter _eventJournal;
	private static java.io.File _eventJournalFile;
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
		_events = new com.livingworlds.botai.events.BotEventBus();
		startEventJournal();
		_kernel = new BehaviorKernel(_monitor);
		// Wi 2.1: profiles ride the server DB pool; a DB outage must not take
		// the kernel down — bots run with seeded in-memory defaults instead.
		try
		{
			_profiles = new ProfileService(new BotProfileDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection()));
			_grudges = new com.livingworlds.botai.mind.GrudgeService(new com.livingworlds.botai.persistence.GrudgeDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection()));
			_events.subscribe(BotEventType.DEATH, _grudges::onEvent);
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi profiles unavailable, running without persistence: " + t);
		}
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
			final StringBuilder metrics = new StringBuilder("BotAi events:");
			for (Map.Entry<com.livingworlds.botai.events.BotEventType, Long> e : _events.snapshot().entrySet())
			{
				if (e.getValue() > 0)
				{
					metrics.append(' ').append(e.getKey()).append('=').append(e.getValue());
				}
			}
			LOGGER.info(metrics.toString());
			flushEventJournal();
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

	/** Wi 1.7: jsonl journal with one-generation rotation, flushed by the export timer. */
	private static void startEventJournal()
	{
		if (!BotAiConfig.EVENT_LOG_ENABLED)
		{
			return;
		}
		try
		{
			_eventJournalFile = java.nio.file.Path.of("log", "BotAi-events.jsonl").toFile();
			_eventJournalFile.getParentFile().mkdirs();
			_eventJournal = new java.io.BufferedWriter(new java.io.FileWriter(_eventJournalFile, true));
		}
		catch (Exception e)
		{
			LOGGER.warning("BotAi: event journal disabled (" + e.getMessage() + ")");
			_eventJournal = null;
			return;
		}
		for (com.livingworlds.botai.events.BotEventType t : com.livingworlds.botai.events.BotEventType.values())
		{
			_events.subscribe(t, e -> journal(e));
		}
	}

	private static void journal(com.livingworlds.botai.events.BotEvent event)
	{
		try
		{
			_eventJournal.write(event.toJson());
			_eventJournal.newLine();
			if (_eventJournalFile.length() > BotAiConfig.EVENT_LOG_MAX_BYTES)
			{
				_eventJournal.flush();
				final java.io.File rotated = new java.io.File(_eventJournalFile.getParentFile(), "BotAi-events.jsonl.1");
				rotated.delete();
				_eventJournal.close();
				_eventJournalFile.renameTo(rotated);
				_eventJournal = new java.io.BufferedWriter(new java.io.FileWriter(_eventJournalFile, true));
			}
		}
		catch (Exception e)
		{
			// never let the journal kill a tick; the bus already counts errors
		}
	}

	private static void flushEventJournal()
	{
		try
		{
			if (_eventJournal != null)
			{
				_eventJournal.flush();
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("BotAi: event journal flush failed: " + e.getMessage());
		}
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
		/** Wi 2.1: deterministic personality; consumed by Wi 2.2 thresholds. */
		private BotProfile _profile;
		private long _l1LastMs;
		private long _l1Tick;
		private volatile TargetFacts _bestTarget;
		private volatile long _intendedTargetId;
		private volatile boolean _focusAdopted;
		private volatile int _lastEnemyCount;
		private volatile int[] _lastHostilePos;
		private volatile SafePoint _safePoint;
		private long _attackHoldUntilMs;
		private CombatState _lastState = CombatState.IDLE;
		private long _lastSeenAtMs;
		private int[] _lastSeenPos;
		private boolean _pursuing;
		private boolean _pursuitLogged;

		LivingBotAdapter(long livingBotId)
		{
			_id = livingBotId;
			// Wi 2.1: load-or-seed the personality; DB hiccups degrade to
			// in-memory defaults, never to a dead bot.
			if (_profiles != null)
			{
				try
				{
					final Player p = hotBots().get(livingBotId);
					_profile = _profiles.profileOf((int) livingBotId, p == null ? null : p.getName());
				}
				catch (Throwable ignored)
				{
				}
			}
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
			if (t.state() != _lastState)
			{
				event(_lastState == CombatState.DEAD ? null : transitionEvent(t.state()), 0);
			}
			if (BotAiConfig.ASSIST_SELF_TEST && (t.state() != _lastState))
			{
				LOGGER.info("BotAi FSM bot=" + player.getName() + " " + _lastState + " -> " + t.state());
				if (t.state() == CombatState.ENGAGE)
				{
					// §12.4 jitter; Wi 2.2: low-loyalty bots also dawdle before
					// following the party into the fight (orderDelayMs).
					_attackHoldUntilMs = System.currentTimeMillis() + EngageJitter.ms(_id) + com.livingworlds.botai.mind.TraitTuning.orderDelayMs(_profile);
				}
			}
			if ((t.state() == CombatState.RETREAT) && (_safePoint == null))
			{
				// §12.3: pick the safe point once per retreat, keep it until arrival
				final int[] hostileAt = (_lastHostilePos != null) ? _lastHostilePos : new int[]
				{
					player.getX() + 400, player.getY(), player.getZ()
				};
				_safePoint = SafePoint.of(player.getX(), player.getY(), player.getZ(), hostileAt[0], hostileAt[1], hostileAt[2]);
			}
			else if (t.state() != CombatState.RETREAT)
			{
				_safePoint = null;
			}
			_lastState = t.state();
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
			final List<TargetFacts> candidates = BotAiConfig.ASSIST_SELF_TEST ? syntheticCandidates(_id, _l1Tick) : realCandidates(player);
			_lastEnemyCount = (int) candidates.stream().filter(c -> c.hostility() != HostilityReason.NONE).count();
			final TargetFacts best = L1TargetScoring.pickBest(candidates.stream(), L1TargetScoring.fromConfig(), BotAiConfig.MIN_PVP_LEVEL, BotAiConfig.ATTENTION_RADIUS).orElse(null);
			_bestTarget = best;
			updatePursuit(player, best);
			if (best != null)
			{
				_lastHostilePos = BotAiConfig.ASSIST_SELF_TEST
					? new int[]
					{
						player.getX() + best.distance(), player.getY(), player.getZ() // synthetic: east of the bot
					}
					: hostilePosOf(best.targetId());
			}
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
				HostilityReason reason = hostilityOf(player, p);
				if (reason == HostilityReason.NONE)
				{
					// §9.7: a foreign party in range can still be ambushed
					// "just because" — one roll per minute window per party.
					reason = ambushIfRolled(player, p);
				}
				candidates.add(new TargetFacts(p.getObjectId(), p.getLevel(), gearTierOf(p), classWeightOf(p), (int) player.calculateDistance2D(p), pct(p.getCurrentHp(), p.getMaxHp()), reason, false, p.getObjectId() == leaderTargetId, false));
			});
			return candidates;
		}

		/** Wi 2.5 (§9.7): the spontaneous-skirmish coin; logs + publishes once per trigger. */
		private HostilityReason ambushIfRolled(Player self, Player other)
		{
			final int myLevel = self.getLevel();
			final int theirLevel = other.getLevel();
			// Same attention radius = same band in practice; ±1 tier gate:
			final int tierGap = Math.abs((myLevel / 20) - (theirLevel / 20));
			final double aggression = _profile == null ? 0.5 : _profile.aggression();
			final double risk = _profile == null ? 0.5 : _profile.riskTolerance();
			final Party mine = self.getParty();
			final int advantage = (mine != null ? mine.getMemberCount() : 1) - 1; // unknown enemy size: assume parity
			final int grudge = _grudges == null ? 0 : _grudges.openSeverityFor(self.getObjectId(), other.getObjectId());
			final long window = System.currentTimeMillis() / 60_000L;
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(aggression, advantage, risk, grudge, myLevel, theirLevel, tierGap, window + (_id & 0xFFFF)))
			{
				LOGGER.info("BotAi ambush: bot=" + self.getName() + " party rolls against " + other.getName());
				event(com.livingworlds.botai.events.BotEventType.AMBUSH_STARTED, other.getObjectId());
				return HostilityReason.AMBUSH;
			}
			return HostilityReason.NONE;
		}

		/**
		 * §9.8.2: while the intended target stays visible its last-seen stamp
		 * refreshes; once it leaves the knownlist the bot keeps chasing that
		 * position for pursuitMaxSec, then breaks off and the next scan's pick
		 * takes over. One INFO line per chase, for the AC evidence.
		 */
		private com.livingworlds.botai.events.BotEventType transitionEvent(CombatState to)
		{
			switch (to)
			{
				case DEAD:
					return com.livingworlds.botai.events.BotEventType.DEATH;
				case RETREAT:
					return com.livingworlds.botai.events.BotEventType.RETREAT;
				case REGROUP:
					return com.livingworlds.botai.events.BotEventType.REGROUP;
				default:
					return null;
			}
		}

		private void event(com.livingworlds.botai.events.BotEventType type, long targetId)
		{
			if (type != null)
			{
				_events.publish(new com.livingworlds.botai.events.BotEvent(type, _id, targetId, 0));
			}
		}

		private void updatePursuit(Player player, TargetFacts best)
		{
			final boolean visible = (best != null) && (best.targetId() == _intendedTargetId);
			if (visible)
			{
				_lastSeenAtMs = System.currentTimeMillis();
				_lastSeenPos = (_lastHostilePos != null) ? _lastHostilePos : new int[]
				{
					player.getX() + 400, player.getY(), player.getZ()
				};
				if (_pursuing)
				{
					_pursuing = false;
					_pursuitLogged = false;
				}
				return;
			}
			final long elapsed = (_lastSeenAtMs == 0) ? Long.MAX_VALUE : (System.currentTimeMillis() - _lastSeenAtMs);
			final int pursuitCap = com.livingworlds.botai.mind.TraitTuning.pursuitMaxSec(_profile);
			final Pursuit.Verdict v = Pursuit.decide(false, _pursuing || (_lastSeenAtMs > 0), elapsed, pursuitCap);
			if ((v == Pursuit.Verdict.CONTINUE) && (_lastSeenPos != null))
			{
				if (!_pursuing)
				{
					_pursuing = true;
				}
				if (!_pursuitLogged)
				{
					_pursuitLogged = true;
					LOGGER.info("BotAi pursue: bot=" + player.getName() + " target=" + _intendedTargetId + " lost, chasing last seen position");
					event(com.livingworlds.botai.events.BotEventType.PURSUE_START, _intendedTargetId);
				}
			}
			else if (_pursuing)
			{
				_pursuing = false;
				_pursuitLogged = false;
				LOGGER.info("BotAi pursue: bot=" + player.getName() + " target=" + _intendedTargetId + " broke off (pursuitMaxSec=" + pursuitCap + ")");
				event(com.livingworlds.botai.events.BotEventType.PURSUE_BREAK, _intendedTargetId);
			}
		}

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
			if (Discipline.follows(_id, _l1Tick, com.livingworlds.botai.mind.TraitTuning.orderProbability(_profile)))
			{
				_focusAdopted = true;
				_intendedTargetId = call.targetObjectId();
			}
			// §12.4 overkill: no more than OVERKILL_LIMIT attackers per target;
			// the surplus attacker keeps its own (next-best) target instead.
			if (_intendedTargetId != 0)
			{
				final FocusBus.Focus ownCall = _focusBus.current(partyKey);
				final boolean focusTarget = (ownCall != null) && (_intendedTargetId == ownCall.targetObjectId());
				if (!focusTarget && !_focusBus.claim(partyKey, _id, _intendedTargetId, BotAiConfig.OVERKILL_LIMIT, BotAiConfig.FOCUS_TTL_MS))
				{
					_intendedTargetId = (ownBest != null) ? ownBest.targetId() : 0;
					event(com.livingworlds.botai.events.BotEventType.TARGET_SWITCH, _intendedTargetId);
				}
			}
		}

		/**
		 * Dev-stand assist smoke (Wi 1.4 AC4): deterministic synthetic parties
		 * (key = 1_000_000 + botId%7, leader when botId%3==0) fighting a
		 * synthetic pair — the far heavy target (the leader's threat-based pick)
		 * and the near wounded one (a member's own greedy pick). Perception is
		 * synthetic; FocusBus/Discipline/FSM/executor are the real pipeline.
		 */
		private static List<TargetFacts> syntheticCandidates(long botId, long tick)
		{
			final long partyKey = 1_000_000 + Math.floorMod(botId, 7);
			// Blinking parties (1 in 4): targets visible 4 s, then gone 16 s —
			// long enough to cross pursuitMaxSec so chases break off (Wi 1.6 AC3).
			if ((Math.floorMod(partyKey, 4) == 1) && ((tick % 20) >= 4))
			{
				return new ArrayList<>();
			}
			final long farHeavy = 900_000 + partyKey;
			final long nearWounded = 950_000 + partyKey;
			final List<TargetFacts> candidates = new ArrayList<>();
			// Wi 2.5: every 5th synthetic party meets its neighbor "just
			// because" — AMBUSH hostility + the §9.7 event, so the stand
			// evidence covers the ambush→combat cascade end to end (the coin
			// itself is unit-pinned; real encounters need Wi 2.6 movement).
			final com.livingworlds.botai.layers.HostilityReason synthReason = (Math.floorMod(partyKey, 5) == 2) ? HostilityReason.AMBUSH : HostilityReason.FLAGGED_PK;
			if (synthReason == HostilityReason.AMBUSH)
			{
				LOGGER.info("BotAi ambush: synthetic party " + partyKey + " rolls against neighbor");
				_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.AMBUSH_STARTED, botId, farHeavy, 0));
			}
			candidates.add(TargetFacts.builder().targetId(nearWounded).level(45).gearTier(2).classWeight(0.5).distance(150).hpPct(25).hostility(synthReason).build());
			if ((botId % 3) == 0)
			{
				candidates.add(TargetFacts.builder().targetId(farHeavy).level(60).gearTier(3).classWeight(0.9).distance(400).hpPct(85).hostility(HostilityReason.FLAGGED_PK).build());
			}
			return candidates;
		}

		private static int[] hostilePosOf(long targetObjectId)
		{
			final Player target = World.getInstance().getPlayer((int) targetObjectId);
			return (target != null) ? new int[]
			{
				target.getX(), target.getY(), target.getZ()
			} : null;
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
			// Wi 2.3: full §4.3 table. SPOT_CONTEST needs the anchor spot key
			// (Wi 2.6 PresenceRegistry) — contested=false until then.
			final boolean war = (self.getClan() != null) && (other.getClan() != null) && self.getClan().isAtWarWith(other.getClan());
			final int grudge = _grudges == null ? 0 : _grudges.openSeverityFor(self.getObjectId(), other.getObjectId());
			return com.livingworlds.botai.layers.HostilityVerdict.classify(war, grudge, false, other.getPvpFlag(), false, other.getKarma()).reason();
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
		/** Wi 2.4: this bot's karma verdict; NORMAL for clean bots (no cost). */
		private static com.livingworlds.botai.mind.KarmaPolicy.Verdict karmaVerdict(Player player)
		{
			return com.livingworlds.botai.mind.KarmaPolicy.decide(player.getKarma(), player.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.TOWN), guardNearby(player));
		}

		/** The build's own visibility primitive (see Player.updatePvPColor): guards within engine range. */
		private static boolean guardNearby(Player player)
		{
			final boolean[] seen =
			{
				false
			};
			World.getInstance().forEachVisibleObject(player, org.l2jmobius.gameserver.model.actor.instance.Guard.class, g -> seen[0] = true);
			return seen[0];
		}

		private CombatStimulus buildStimulus(Player player)
		{
			final CombatStimulus.Builder b = CombatStimulus.builder()
				.isDead(player.isDead())
				.selfHpPct(pct(player.getCurrentHp(), player.getMaxHp()))
				.selfMpPct(pct(player.getCurrentMp(), player.getMaxMp()))
				.isArcher(ARCHER_CLASS_IDS.contains(player.getBaseClass()))
				.isHealer(HEALER_CLASS_IDS.contains(player.getBaseClass()))
				// Wi 2.4 (§8.6): a red bot farms passively — its own aggression
				// goes dark unless it is taking damage (hp proxy for under-attack;
				// self-defense stays legal at any karma).
				.hostileNearby(karmaVerdict(player).ordinal() < com.livingworlds.botai.mind.KarmaPolicy.Verdict.FARM_PASSIVE.ordinal()
					? ((_bestTarget != null) || _pursuing)
					: (pct(player.getCurrentHp(), player.getMaxHp()) < 90) && ((_bestTarget != null) || _pursuing))
				.hostileDistance((_bestTarget != null) ? _bestTarget.distance() : (_pursuing ? 600 : 9999))
				.focusTargetPresent(_focusAdopted || ((_bestTarget != null) && _bestTarget.focus()))
				.atSafePoint(arrivedAtSafePoint(player))
				.pursuing(_pursuing)
				.retreatHpPct(_profile == null ? 0 : Math.round(com.livingworlds.botai.mind.TraitTuning.retreatHpPct(_profile) * 100));
			// Hostility comes from the L1 scan above (Wi 1.3); focus from the
			// assist protocol (Wi 1.4): adoption flag or L1 leader-target match;
			// retreat + safe point from §12.3 (Wi 1.5).
			final Party party = player.getParty();
			int hpSum = 0;
			int members = 0;
			int lowest = 100;
			int alive = 0;
			boolean leaderAlive = true;
			if (party != null)
			{
				for (Player member : party.getMembers())
				{
					if (member == null)
					{
						continue;
					}
					members++;
					hpSum += pct(member.getCurrentHp(), member.getMaxHp());
					if (!member.isDead())
					{
						alive++;
						lowest = Math.min(lowest, pct(member.getCurrentHp(), member.getMaxHp()));
					}
					if (party.getLeader() == member)
					{
						leaderAlive = !member.isDead();
					}
				}
			}
			else
			{
				members = 1;
				hpSum = player.isDead() ? 0 : pct(player.getCurrentHp(), player.getMaxHp());
				alive = player.isDead() ? 0 : 1;
				lowest = hpSum;
			}
			b.partyLowestHpPct(lowest).partyAliveCount(alive);
			if (BotAiConfig.ASSIST_SELF_TEST && (party == null) && (Math.floorMod(_id, 7) % 2 == 0))
			{
				// wounded synthetic party: forces the §12.3 HP source of the
				// retreat signal so the RETREAT -> REGROUP edge is observable
				b.retreatSignal(true);
			}
			else if (members > 0)
			{
				b.retreatSignal(RetreatSignal.shouldRetreat(hpSum / members, leaderAlive, alive, _lastEnemyCount));
			}
			return b.build();
		}

		private boolean arrivedAtSafePoint(Player player)
		{
			if (_safePoint == null)
			{
				return false;
			}
			return player.calculateDistance2D(new Location(_safePoint.x(), _safePoint.y(), _safePoint.z())) <= BotAiConfig.SAFE_POINT_RADIUS;
		}

		/** Maps FSM actions onto existing engine paths; un-wired casts are Wi 1.4. */
		private void execute(Player player, L0CombatFsm.Transition t)
		{
			for (CombatAction action : t.actions())
			{
				switch (action)
				{
					case MOVE_AWAY:
						if (_pursuing && (_lastSeenPos != null))
						{
							player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, new Location(_lastSeenPos[0], _lastSeenPos[1], _lastSeenPos[2])));
						}
						else
						{
							moveAwayFromNearestHostile(player);
						}
						break;
					case MOVE_TO_SAFE:
						moveToSafePoint(player);
						break;
					case USE_HP_POTION:
						drinkPotion(player, HP_POTION_IDS);
						event(com.livingworlds.botai.events.BotEventType.POTION, 0);
						break;
					case USE_MP_POTION:
						drinkPotion(player, MP_POTION_IDS);
						event(com.livingworlds.botai.events.BotEventType.POTION, 1);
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

		/** §12.3: walk to the retreat's safe point (geo-validated, engine move). */
		private void moveToSafePoint(Player player)
		{
			final SafePoint sp = _safePoint;
			if (sp == null)
			{
				moveAwayFromNearestHostile(player);
				return;
			}
			player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, new Location(sp.x(), sp.y(), sp.z())));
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
			if (System.currentTimeMillis() < _attackHoldUntilMs)
			{
				return; // §12.4 engage jitter: the world action waits, the decision still counts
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
