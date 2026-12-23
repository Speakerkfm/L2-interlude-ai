package com.livingworlds.botai.kernel;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import com.livingworlds.botai.director.Hunt;
import com.livingworlds.botai.director.RbHuntLedger;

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
	static final Logger LOGGER = Logger.getLogger(BotAiBootstrap.class.getName());

	private static BehaviorKernel _kernel;
	private static TickRoster _roster;
	private static TickMonitor _monitor;
	/** Wi 2.1: profiles on the server DB pool; null until init() (game-free tests never touch it). */
	static ProfileService _profiles;
	/** Wi 2.3: grudge bookkeeping; null without DB. */
	static com.livingworlds.botai.mind.GrudgeService _grudges;
	/** Wi 2.7: anchor presence; in-memory, event-fed, never read by targeting. */
	static com.livingworlds.botai.director.PresenceRegistry _presence;
	static com.livingworlds.botai.social.SpotClaims _claims;
	static com.livingworlds.botai.persistence.WarEventDao _warEvents;
	/** R2: the hunt lifecycle state machine (director/RbHuntLedger); the kernel applies effects. */
	static final com.livingworlds.botai.director.RbHuntLedger _rbLedger = new com.livingworlds.botai.director.RbHuntLedger();
	private static final java.util.Set<Integer> _epicIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
	static final java.util.Map<Long, Long> _pkPatrols = new java.util.concurrent.ConcurrentHashMap<>();
	static final java.util.Map<Long, Long> _pkPatrolEnd = new java.util.concurrent.ConcurrentHashMap<>();
	private static com.livingworlds.botai.social.MercService _mercs;
	private static com.livingworlds.botai.director.ActivityWindows _windows;
	static volatile com.livingworlds.botai.director.MassState _mass;
	private static final java.util.Map<Long, Long> _massLastEnd = new java.util.concurrent.ConcurrentHashMap<>();
	private static java.util.List<Integer> _standClanIds = java.util.List.of();
	/** Wi 2.6: zone anchors from data/botai/zone-anchors.json (empty without the file). */
	static final java.util.List<com.livingworlds.botai.mind.Anchor> _anchors = new java.util.ArrayList<>();
	/** M29: every anchor incl. approach-only waypoints — routing and nearest
	 * resolution need them, the farm pool must not offer them. */
	private static final java.util.List<com.livingworlds.botai.mind.Anchor> _allAnchors = new java.util.ArrayList<>();
	/** M29: deep lair waypoints are epic-approach aids, not farm spots — the
	 * repick ladder GK'd farmers INTO the Queen Ant lair (Draethdil 81k jump,
	 * dist=0 on her cell, then eaten). */
	private static final java.util.Set<String> NON_FARM_ANCHORS = java.util.Set.of("ant-nest-4");
 
	static com.livingworlds.botai.director.GeoLearned _geoLearned;
	static com.livingworlds.botai.director.GeoRouter _geoRouter;
	private static java.nio.file.Path _geoLearnedFile;
	private static com.livingworlds.botai.director.HotTriggers _hotTriggers;
	private static volatile int _lastIncidentsPerHour;
	/** M38: real PvP rate — timestamps of every bot-vs-bot kill. The KPI used
	 * to count vendetta-only SKIRMISH war_events (0 forever on this world)
	 * while 42 real kills rolled in 15 minutes, so KPI_TOPUP starved at a
	 * 33x-lie and force-fed cold bots into the cruma grinder. */
	private static final java.util.Deque<Long> _pvpKillMs = new java.util.concurrent.ConcurrentLinkedDeque<>();
	/** M38: per-anchor kill timestamps (capped) — the grinder filter for hot wakes. */
	private static final java.util.Map<String, java.util.Deque<Long>> _anchorKillMs = new java.util.concurrent.ConcurrentHashMap<>();
	/** M41: murder episode {ascendMs, kills} by bot id — survives adapter
	 * re-creation (keep-warm churn re-ASCENDed the same karma 42 times a
	 * boot, hiding the true marathon length behind a fresh 'since' each time). */
	static final java.util.Map<Long, long[]> _murderEpisode = new java.util.concurrent.ConcurrentHashMap<>();
	// ---- M39: feature observability — the structured gauges l2admin renders ----
	/** Current FSM-state histogram over live adapters (released on detach). */
	static final java.util.Map<CombatState, java.util.concurrent.atomic.AtomicInteger> _fsmStates = new java.util.concurrent.ConcurrentHashMap<>();
	/** Current goal histogram over live adapters. */
	static final java.util.Map<com.livingworlds.botai.mind.Goal, java.util.concurrent.atomic.AtomicInteger> _goalNow = new java.util.concurrent.ConcurrentHashMap<>();
	/** Cumulative hostility reasons of PICKED targets (what actually drives PvP). */
	static final java.util.Map<HostilityReason, java.util.concurrent.atomic.AtomicLong> _hostPicked = new java.util.concurrent.ConcurrentHashMap<>();
	/** FSM oscillation counter: a transition straight back to the pre-previous state. */
	static final java.util.concurrent.atomic.AtomicLong _oscCount = new java.util.concurrent.atomic.AtomicLong();
	/** Retreat entries by trigger source (first-true of hp/leader/outnumbered). */
	static final java.util.concurrent.atomic.AtomicLong _retreatHp = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong _retreatLeader = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong _retreatOutnumbered = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong _chainCaps = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong _ambushRolls = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong _ambushFired = new java.util.concurrent.atomic.AtomicLong();
	/** Hunt funnel (cumulative since boot) + assign→engage march accumulator. */
	private static final java.util.concurrent.atomic.AtomicLong _hfAssigned = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfEngaged = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfKilled = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfClosed = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfWiped = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfExpiredIdle = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfExpiredStale = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfDropped = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong _hfMigrated = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfMarchMs = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfMarchN = new java.util.concurrent.atomic.AtomicLong();

	static void gaugeInc(java.util.Map<?, java.util.concurrent.atomic.AtomicInteger> map, Object key)
	{
		@SuppressWarnings("unchecked")
		final java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger> m = (java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger>) map;
		m.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
	}

	static void gaugeDec(java.util.Map<?, java.util.concurrent.atomic.AtomicInteger> map, Object key)
	{
		@SuppressWarnings("unchecked")
		final java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger> m = (java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger>) map;
		final java.util.concurrent.atomic.AtomicInteger n = m.get(key);
		if (n != null)
		{
			n.decrementAndGet();
		}
	}

	static void counterInc(java.util.Map<?, java.util.concurrent.atomic.AtomicLong> map, Object key)
	{
		@SuppressWarnings("unchecked")
		final java.util.Map<Object, java.util.concurrent.atomic.AtomicLong> m = (java.util.Map<Object, java.util.concurrent.atomic.AtomicLong>) map;
		m.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicLong()).incrementAndGet();
	}
	static
	{
		// CSV companion of zone-anchors.json (generated by scripts/extract-anchors.py):
		// the game build ships no JSON parser, and this loader must stay dependency-free.
		for (java.nio.file.Path c : new java.nio.file.Path[]
		{
			java.nio.file.Path.of("data", "botai", "zone-anchors.csv"), // repo-root cwd (tests)
			java.nio.file.Path.of("..", "..", "..", "data", "botai", "zone-anchors.csv"), // dist/game cwd -> repo root
			java.nio.file.Path.of("..", "..", "data", "botai", "zone-anchors.csv") // server-dir root
		})
		{
			if (!java.nio.file.Files.exists(c))
			{
				continue;
			}
			try (java.io.BufferedReader r = java.nio.file.Files.newBufferedReader(c))
			{
				String line = r.readLine(); // header
				while ((line = r.readLine()) != null)
				{
					final String[] f = line.split(",", -1);
					if (f.length < 7)
					{
						continue;
					}
					final com.livingworlds.botai.mind.Anchor a = new com.livingworlds.botai.mind.Anchor(f[0], Integer.parseInt(f[1]), Integer.parseInt(f[2]), Double.parseDouble(f[3]), Integer.parseInt(f[4]), Integer.parseInt(f[5]), Integer.parseInt(f[6]));
					_allAnchors.add(a);
					if (!NON_FARM_ANCHORS.contains(f[0]))
					{
						_anchors.add(a);
					}
				}
			}
			catch (Throwable t)
			{
				LOGGER.warning("BotAi anchors: failed to read " + c + ": " + t);
			}
			if (!_anchors.isEmpty())
			{
				LOGGER.info("BotAi anchors: " + _anchors.size() + " loaded from " + c);
				// Wi 5.6: learned-geo store + router over the same anchors;
				// resolve the repo-root data dir the same way the CSV does
				_geoLearned = new com.livingworlds.botai.director.GeoLearned();
				// preferred default is the repo-root candidate; an existing file
				// anywhere wins only when the preferred one is absent
				final java.nio.file.Path[] cands =
				{
					java.nio.file.Path.of("..", "..", "..", "data", "botai", "geo-learned.json"), // dist/game cwd -> repo root (preferred)
					java.nio.file.Path.of("..", "..", "data", "botai", "geo-learned.json"), // server-dir root
					java.nio.file.Path.of("data", "botai", "geo-learned.json") // repo-root cwd (tests)
				};
				java.nio.file.Path learnedFile = cands[0];
				for (java.nio.file.Path cand : cands)
				{
					if (java.nio.file.Files.exists(cand))
					{
						learnedFile = cand;
						break;
					}
				}
				_geoLearnedFile = learnedFile;
				_geoLearned.load(learnedFile);
				final java.util.List<com.livingworlds.botai.director.GeoLearned.Anchor> routing = new java.util.ArrayList<>();
				for (com.livingworlds.botai.mind.Anchor a : _allAnchors)
				{
					routing.add(new com.livingworlds.botai.director.GeoLearned.Anchor(a.name(), a.x(), a.y(), 0));
				}
				_geoRouter = new com.livingworlds.botai.director.GeoRouter(routing, _geoLearned, 8000, 15000);
				LOGGER.info("BotAi geo: learned store on (" + learnedFile + ")");
				break;
			}
		}
	}
	private static ScheduledThreadPoolExecutor _exporter;
	static L0CombatFsm _l0;
	static FocusBus _focusBus;
	static com.livingworlds.botai.events.BotEventBus _events;
	private static java.io.BufferedWriter _eventJournal;
	private static java.io.File _eventJournalFile;
	/** Wi 2.9b: per-cast combat journal (owner request — bot-vs-bot skill use). */
	private static com.livingworlds.botai.persistence.WarChestDao _chests;
	private static volatile long _econM0;
	private static java.io.BufferedWriter _combatJournal;
	private static java.io.File _combatJournalFile;
	private static final Object COMBAT_JR_LOCK = new Object();
	private static java.io.BufferedWriter _directorJournal;
	private static final Object DIRECTOR_JR_LOCK = new Object();
	private static final Object EVENT_JR_LOCK = new Object();
	/** Wi 3.4: the council stack and its cadence counter. */
	private static com.livingworlds.botai.social.ClanCouncil _council;
	private static int _clanTick;
	private static int _directorTick;
	private static com.livingworlds.botai.director.WorldDirector _director;
	private static final java.util.Set<Integer> _threatClans = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
	private static ScheduledThreadPoolExecutor _selfTest;
	static final java.util.concurrent.atomic.AtomicLong ASSIST_TOTAL = new java.util.concurrent.atomic.AtomicLong();
	static final java.util.concurrent.atomic.AtomicLong ASSIST_FOCUS = new java.util.concurrent.atomic.AtomicLong();

	private BotAiBootstrap()
	{
	}

	/** The M39 tick histogram export (gen-dashboard input). */
	private static final java.nio.file.Path TICK_EXPORT = java.nio.file.Path.of("log", "BotAi-ticks.txt");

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
			// Wi 3.4: the council — LLM when enabled and keyed, deterministic
			// fallback otherwise. Key comes from env (never the ini).
			_council = new com.livingworlds.botai.social.ClanCouncil(
				com.livingworlds.botai.llm.LlmGateway.fromConfig(new com.livingworlds.botai.persistence.LlmCallDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection())),
				new com.livingworlds.botai.persistence.CouncilDecisionDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection()),
				new com.livingworlds.botai.social.CouncilLedger(System::currentTimeMillis),
				200);
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi profiles unavailable, running without persistence: " + t);
		}
		_presence = new com.livingworlds.botai.director.PresenceRegistry();
		_claims = new com.livingworlds.botai.social.SpotClaims();
		_windows = new com.livingworlds.botai.director.ActivityWindows(BotAiConfig.PRIME_TIME_START, BotAiConfig.PRIME_TIME_END, BotAiConfig.NIGHT_SLEEP_SHARE);
		_warEvents = new com.livingworlds.botai.persistence.WarEventDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection());
		spawnStandEpics();
		standWarPrimer();
		_mercs = new com.livingworlds.botai.social.MercService(new com.livingworlds.botai.persistence.WarChestDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection()));
		// Wi 5.3: the same chest dao feeds the war-economy flows.
		_chests = new com.livingworlds.botai.persistence.WarChestDao(() -> org.l2jmobius.commons.database.DatabaseFactory.getConnection());
		org.l2jmobius.gameserver.handler.VoicedCommandHandler.getInstance().registerHandler(new com.livingworlds.botai.social.MercCommand(_mercs));
		if (BotAiConfig.MERC_STAND_PRIME && (_standClanIds.size() >= 1))
		{
			_mercs.primeChest(_standClanIds.get(0), 5_000_000);
			LOGGER.info("BotAi stand: primed war chest of clan " + _standClanIds.get(0) + " with 5M adena");
		}
		_roster = new TickRoster(BotAiBootstrap::hotBots, LivingBotAdapter::new, _kernel, 5000L);
		_exporter = new ScheduledThreadPoolExecutor(1, r ->
		{
			final Thread t = new Thread(r, "BotAi-Export");
			t.setDaemon(true);
			return t;
		});
		_exporter.setRemoveOnCancelPolicy(true);
		_exporter.scheduleWithFixedDelay(BotAiBootstrap::periodicSweep, 60, 60, TimeUnit.SECONDS);
		if (BotAiConfig.GEO_HEALER_ENABLED)
		{
			_geoHealer = new com.livingworlds.botai.director.GeoHealer(BotAiConfig.GEO_STUCK_WINDOW_SEC, BotAiConfig.GEO_STUCK_MIN_DELTA, BotAiConfig.GEO_SPOT_BLACKLIST_MIN, BotAiConfig.ANCHOR_BENCH_RETRY_MIN, BotAiConfig.GEO_DEMOTE_STRIKES, _geoLearned);
			_exporter.scheduleWithFixedDelay(GeoHealerPass.INSTANCE, BotAiConfig.GEO_HEALER_PERIOD_SEC, BotAiConfig.GEO_HEALER_PERIOD_SEC, TimeUnit.SECONDS);
			LOGGER.info("BotAi geo: healer on (period " + BotAiConfig.GEO_HEALER_PERIOD_SEC + "s, window " + BotAiConfig.GEO_STUCK_WINDOW_SEC + "s)");
		}
		LOGGER.info("BotAi: enabled (" + BotAiConfig.SHARD_COUNT + " shards, L0 " + BotAiConfig.L0_PERIOD_MS + "/" + BotAiConfig.L0_IDLE_PERIOD_MS + " ms)");
		LOGGER.info("BotAi: director cycle=" + BotAiConfig.DIRECTOR_CYCLE_MINUTES + " giniAlert=" + BotAiConfig.GINI_ALERT + " eventsMax=" + BotAiConfig.EVENTS_MAX_CONCURRENT);
		if (BotAiConfig.SELF_TEST)
		{
			startSelfTest();
		}
	}

	/** The 60s periodic sweep: tick export, gauge lines, journals, cadenced passes.
	 * 48h-soak lesson: one OOME anywhere below suppressed this task
	 * forever (scheduleWithFixedDelay semantics — Error escapes) and
	 * the whole periodic layer (events line, director, wars, healer
	 * stats) died at hour 3.7 while shards kept running. Skip the
	 * cycle, log, survive. */
	private static void periodicSweep()
	{
		try
		{
			_monitor.writeExport(TICK_EXPORT);
		}
		catch (Exception e)
		{
			LOGGER.warning("BotAi: tick export failed: " + e.getMessage());
		}
		try
		{
			logWorldGauges();
			logBotGauges();
			flushEventJournal();
			flushCombatJournal();
			keepWarmTick();
			rbHuntTick();
			healDrain();
			if (BotAiConfig.ACTIVITY_WINDOWS_ENABLED && (_windows != null))
			{
				final int h = java.time.LocalTime.now().getHour();
				final int cls = _windows.classify(h);
				LOGGER.info("BotAi windows: hour=" + h + " cls=" + (cls == com.livingworlds.botai.director.ActivityWindows.PRIME ? "PRIME" : cls == com.livingworlds.botai.director.ActivityWindows.NIGHT ? "NIGHT" : "DAY") + " sleep=" + _windows.sleepShare(h) + " lower=" + _windows.lowerBandDensity(h));
			}
			massBattleTick();
			if (BotAiConfig.GEO_HEALER_ENABLED)
			{
				LOGGER.info("BotAi geo: seen=" + _geoSeen + " fixed=" + _geoFixed + " queued=" + _geoFixQueue.size());
			}
			cadencedPasses();
		}
		catch (Throwable th)
		{
			LOGGER.warning("BotAi periodic: cycle skipped: " + th);
		}
	}

	/** The cadenced passes: pk-patrol expiry, council every 5th cycle, director
	 * by its configured minutes, Wi 5.8 hot triggers, Wi 5.6 learned-store flush. */
	private static void cadencedPasses()
	{
		// Wi 4.4: expire patrol windows so the cap frees up
		final long sweepNow = System.currentTimeMillis();
		_pkPatrols.values().removeIf(until -> until < sweepNow);
		if ((++_clanTick % 5) == 0)
		{
			clanSenseTick();
		}
		if ((++_directorTick % Math.max(1, BotAiConfig.DIRECTOR_CYCLE_MINUTES)) == 0)
		{
			directorTick();
		}
		// Wi 5.8: cold->hot triggers (owner decision, 7 of 17)
		if (BotAiConfig.HOT_TRIGGERS_ENABLED)
		{
			hotTriggersTick();
		}
		// Wi 5.6: flush the learned store every 5th minute
		if ((++_directorTick % 5) == 0)
		{
			if (_geoLearned != null)
			{
				_geoLearned.expireBlocked(30 * 60_000L);
				_geoLearned.save(_geoLearnedFile);
			}
		}
	}

	/** M39/48h-soak observability: presence, assist share, event counters. */
	private static void logWorldGauges()
	{
		if (_presence != null)
		{
			final var snap = _presence.snapshot(System.currentTimeMillis());
			int busy = 0;
			for (int n : snap.occupancy().values())
			{
				if (n >= 2)
				{
					busy++;
				}
			}
			LOGGER.info("BotAi presence: anchors=" + snap.occupancy().size() + " busy2+=" + busy);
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
	}

	/** M39 structured feature gauges — parsed by gen-dashboard into the
	 * l2admin "BotAi features" page. Gauges = current, counters = since boot. */
	private static void logBotGauges()
	{
		final StringBuilder hunts = new StringBuilder("BotAi hunts: active=" + _rbLedger.size() + "/" + BotAiConfig.RB_HUNT_MAX_CONCURRENT);
		hunts.append(" assigned=").append(_hfAssigned.get()).append(" engaged=").append(_hfEngaged.get());
		hunts.append(" killed=").append(_hfKilled.get()).append(" closed=").append(_hfClosed.get());
		hunts.append(" expiredIdle=").append(_hfExpiredIdle.get()).append(" expiredStale=").append(_hfExpiredStale.get());
		hunts.append(" wiped=").append(_hfWiped.get()).append(" dropped=").append(_hfDropped.get()).append(" migrated=").append(_hfMigrated.get());
		hunts.append(" marchAvgMin=").append(_hfMarchN.get() == 0 ? "-" : String.format(java.util.Locale.ROOT, "%.1f", _hfMarchMs.get() / 60000.0 / _hfMarchN.get()));
		LOGGER.info(hunts.toString());
		final StringBuilder states = new StringBuilder("BotAi states:");
		for (CombatState s : CombatState.values())
		{
			final java.util.concurrent.atomic.AtomicInteger n = _fsmStates.get(s);
			if ((n != null) && (n.get() > 0))
			{
				states.append(' ').append(s.name()).append('=').append(n.get());
			}
		}
		states.append(" osc=").append(_oscCount.get());
		LOGGER.info(states.toString());
		final StringBuilder goals = new StringBuilder("BotAi goals:");
		for (com.livingworlds.botai.mind.Goal g : com.livingworlds.botai.mind.Goal.values())
		{
			final java.util.concurrent.atomic.AtomicInteger n = _goalNow.get(g);
			if ((n != null) && (n.get() > 0))
			{
				goals.append(' ').append(g.name()).append('=').append(n.get());
			}
		}
		goals.append(" focusDenied=").append(com.livingworlds.botai.layers.FocusBus.DENIED.get());
		goals.append(" chainCaps=").append(_chainCaps.get());
		goals.append(" ambushRolls=").append(_ambushRolls.get()).append(" ambushFired=").append(_ambushFired.get());
		LOGGER.info(goals.toString());
		final StringBuilder host = new StringBuilder("BotAi hostility:");
		for (HostilityReason r : HostilityReason.values())
		{
			final java.util.concurrent.atomic.AtomicLong n = _hostPicked.get(r);
			if ((n != null) && (n.get() > 0))
			{
				host.append(' ').append(r.name()).append('=').append(n.get());
			}
		}
		LOGGER.info(host.toString());
		LOGGER.info("BotAi retreat: hp=" + _retreatHp.get() + " leader=" + _retreatLeader.get() + " outnumbered=" + _retreatOutnumbered.get());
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
		if (BotAiConfig.COMBAT_JOURNAL)
		{
			try
			{
				_combatJournalFile = java.nio.file.Path.of("log", "BotAi-combat.jsonl").toFile();
				_combatJournalFile.getParentFile().mkdirs();
				_combatJournal = new java.io.BufferedWriter(new java.io.FileWriter(_combatJournalFile, true));
				LOGGER.info("BotAi: combat journal on (log/BotAi-combat.jsonl)");
			}
			catch (Exception e)
			{
				LOGGER.warning("BotAi: combat journal disabled (" + e.getMessage() + ")");
				_combatJournal = null;
			}
		}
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
			// Wi 4.10 fix: 8 shard threads append concurrently — an unlocked
			// rotation race left a writer bound to the renamed inode and the
			// journal froze (4h acceptance event-stall, counters kept growing).
			synchronized (EVENT_JR_LOCK)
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

	/** Wi 2.9b: per-cast combat journal — which skill a bot used on whom (owner request). */
	static void journalSkillUse(long botId, org.l2jmobius.gameserver.model.actor.Player caster, org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureSkillUse event)
	{
		try
		{
			synchronized (COMBAT_JR_LOCK)
			{
				if (_combatJournal == null)
				{
					return;
				}
				final org.l2jmobius.gameserver.model.skill.Skill s = event.getSkill();
				final org.l2jmobius.gameserver.model.WorldObject t = event.getTarget();
				boolean pvp = false;
				String targetName = "";
				if (t instanceof org.l2jmobius.gameserver.model.actor.Player)
				{
					final org.l2jmobius.gameserver.model.actor.Player tp = (org.l2jmobius.gameserver.model.actor.Player) t;
					targetName = tp.getName();
					pvp = hotBots().containsValue(tp);
				}
				else if (t != null)
				{
					targetName = t.getName();
				}
				// Owner decision: enemy casts only — self/party buffs, potions
				// and toggles (Soul Cry, auras) drowned the signal.
				final boolean enemy = (t != caster)
					&& ((t instanceof org.l2jmobius.gameserver.model.actor.Attackable) || ((t instanceof org.l2jmobius.gameserver.model.actor.Player) && pvp));
				if (!enemy)
				{
					return;
				}
				_combatJournal.write(combatSkillLine(botId, caster, s, t, pvp, targetName));
				_combatJournal.newLine();
				_combatJournal.flush();
				rotateCombatJournal();
			}
		}
		catch (Throwable ignored)
		{
			// never let the journal kill a game-thread cast
		}
	}

	private static String combatSkillLine(long botId, org.l2jmobius.gameserver.model.actor.Player caster, org.l2jmobius.gameserver.model.skill.Skill s, org.l2jmobius.gameserver.model.WorldObject t, boolean pvp, String targetName)
	{
		final StringBuilder js = new StringBuilder(160);
		js.append("{\"ts\":").append(System.currentTimeMillis()).append(",\"type\":\"SKILL_USE\",\"botId\":").append(botId).append(",\"bot\":\"").append(caster.getName()).append('"');
		if (s != null)
		{
			js.append(",\"skillId\":").append(s.getId()).append(",\"skill\":\"").append(s.getName()).append('"').append(",\"magic\":").append(s.isMagic());
		}
		js.append(",\"targetId\":").append(t == null ? 0 : t.getObjectId()).append(",\"target\":\"").append(targetName).append("\",\"pvp\":").append(pvp);
		final Party cp = caster.getParty();
		js.append(",\"party\":").append((cp != null) && (cp.getLeader() != null) ? cp.getLeader().getObjectId() : botId);
		js.append(",\"bx\":").append(caster.getX()).append(",\"by\":").append(caster.getY());
		js.append(",\"tx\":").append(t == null ? 0 : t.getX()).append(",\"ty\":").append(t == null ? 0 : t.getY());
		if (t instanceof org.l2jmobius.gameserver.model.actor.Player)
		{
			final Party tpp = ((org.l2jmobius.gameserver.model.actor.Player) t).getParty();
			js.append(",\"tparty\":").append((tpp != null) && (tpp.getLeader() != null) ? tpp.getLeader().getObjectId() : 0);
		}
		js.append('}');
		return js.toString();
	}

	/** Size-capped rotation: keep one .1 generation, then append fresh. */
	private static void rotateCombatJournal() throws java.io.IOException
	{
		if (_combatJournalFile.length() > BotAiConfig.EVENT_LOG_MAX_BYTES)
		{
			final java.io.File rotated = new java.io.File(_combatJournalFile.getParentFile(), "BotAi-combat.jsonl.1");
			rotated.delete();
			_combatJournal.close();
			_combatJournalFile.renameTo(rotated);
			_combatJournal = new java.io.BufferedWriter(new java.io.FileWriter(_combatJournalFile, true));
		}
	}

	private static void flushCombatJournal()
	{
		try
		{
			synchronized (COMBAT_JR_LOCK)
			{
				if (_combatJournal != null)
				{
					_combatJournal.flush();
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("BotAi: combat journal flush failed: " + e.getMessage());
		}
	}

	/**
	 * Wi 4.2 (§9.2): raid-boss hunt scheduler — one pass per minute. Assigns
	 * idle in-band parties to alive lower-band bosses (cap 2 per boss,
	 * global concurrent cap), records RAID_BOSS war_events on kills and
	 * benches bosses that wiped their hunters. Deterministic, no LLM (§7.6).
	 */
	/** Wi 5.7 monitoring: display name of a hot party's leader (party key is
	 * the leader's own key — a solo bot is its own leader). */
	static String partyLeaderOf(long partyKey)
	{
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p != null) && (LivingBotAdapter.partyKeyOf(p, e.getKey()) == partyKey))
			{
				return p.getName();
			}
		}
		return null;
	}

	/** Wi 5.7 monitoring: live member count of a hot party (for event participants). */
	private static Integer partySizeOf(long partyKey)
	{
		int n = 0;
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p != null) && (LivingBotAdapter.partyKeyOf(p, e.getKey()) == partyKey))
			{
				n++;
			}
		}
		return n == 0 ? null : n;
	}

	/**
	 * Wi 4.2/4.3 (§9.2): the 60s raid-hunt cycle. R2 (2026-12-22): the
	 * lifecycle state and decisions live in director/RbHuntLedger
	 * (unit-pinned by RbHuntLedgerTest against the M5-M37 episodes); this
	 * side collects engine facts and applies effects - every log line is
	 * byte-stable for the dashboard parsers.
	 */
	private static void rbHuntTick()
	{
		// M31: one-shot crest assignment once the clan table is up.
		com.livingworlds.botai.social.ClanCrests.assignAllOnce();
		if (!BotAiConfig.RB_HUNT_ENABLED && !BotAiConfig.EPIC_HUNT_ENABLED)
		{
			return;
		}
		try
		{
			final long now = System.currentTimeMillis();
			// party snapshots from hot bots (leader view)
			final Map<Long, com.livingworlds.botai.director.RbPlan.PartyRef> refs = new java.util.HashMap<>();
			// M5: party key -> member objectIds, for hunt migration when the
			// engine reshuffles organic parties under a live hunt.
			final Map<Long, java.util.Set<Long>> liveMembers = new java.util.HashMap<>();
			collectPartyFacts(refs, liveMembers);
			huntMaintainPass(now, liveMembers);
			refreshHuntCoordinates();
			assignPass(now, refs, liveMembers, scanAliveTargets());
		}
		catch (Throwable t)
		{
			// A throwing periodic task is cancelled silently by the executor.
			LOGGER.warning("BotAi rb hunt tick failed: " + t);
		}
	}

	/** Party refs (leader view) and member-id snapshots over the hot roster. */
	private static void collectPartyFacts(Map<Long, com.livingworlds.botai.director.RbPlan.PartyRef> refs, Map<Long, java.util.Set<Long>> liveMembers)
	{
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p == null) || !p.isOnline() || p.isDead())
			{
				continue;
			}
			final long pk = LivingBotAdapter.partyKeyOf(p, e.getKey());
			final com.livingworlds.botai.director.RbPlan.PartyRef first = refs.putIfAbsent(Long.valueOf(pk), new com.livingworlds.botai.director.RbPlan.PartyRef(pk, p.getLevel(), p.getX(), p.getY(), p.getZ(), true, p.getParty() != null ? p.getParty().getMemberCount() : 1));
			if ((first != null) && (p.getLevel() > first.maxMemberLevel()))
			{
				refs.put(Long.valueOf(pk), withHigherMax(first, p.getLevel()));
			}
			snapshotMembers(p, pk, liveMembers);
		}
	}

	/** M5: member ids per party key — the hunt survives reshuffles by identity. */
	private static void snapshotMembers(Player p, long pk, Map<Long, java.util.Set<Long>> liveMembers)
	{
		if (p.getParty() == null)
		{
			return;
		}
		final java.util.Set<Long> ids = liveMembers.computeIfAbsent(Long.valueOf(pk), k -> new java.util.HashSet<>());
		for (Player m : p.getParty().getMembers())
		{
			ids.add(Long.valueOf(m.getObjectId()));
		}
	}

	/** M45: raise a ref's highest-member level (the curse gate reads it). */
	private static com.livingworlds.botai.director.RbPlan.PartyRef withHigherMax(com.livingworlds.botai.director.RbPlan.PartyRef ref, int level)
	{
		return new com.livingworlds.botai.director.RbPlan.PartyRef(ref.partyKey(), ref.level(), ref.x(), ref.y(), ref.z(), ref.idle(), ref.members(), level);
	}

	/** Finish/wipe/expiry/migration pass over the live hunts (the ledger decides). */
	private static void huntMaintainPass(long now, Map<Long, java.util.Set<Long>> liveMembers)
	{
		// M5 migrations apply after the pass (no CME, and a second dissolving
		// hunt in the same pass must see the first migration as busy).
		final java.util.List<Object[]> huntMigrations = new java.util.ArrayList<>();
		for (Long key : _rbLedger.keys())
		{
			final Hunt hunt = _rbLedger.huntOf(key.longValue());
			if (hunt == null)
			{
				continue;
			}
			engageScan(key.longValue(), hunt);
			rejoinPass(key.longValue(), hunt, now);
			endHunt(key.longValue(), hunt, now, liveMembers, huntMigrations);
		}
		for (Object[] mv : huntMigrations)
		{
			_rbLedger.put((Long) mv[0], (Hunt) mv[1]);
			// M19: the new carrier's members are pinned too.
			pinHuntMembers(((Hunt) mv[1]).members(), true);
		}
	}

	/**
	 * Wi 5.7 monitoring: first contact with the boss = engage (once per hunt).
	 * Preserved: engagement is only recorded while war_events persistence is up.
	 */
	private static void engageScan(long key, Hunt hunt)
	{
		if ((_warEvents == null) || _rbLedger.engaged(key))
		{
			return;
		}
		if (!partyTargetsBoss(key, hunt.bossId()) || !_rbLedger.tryEngage(key))
		{
			return;
		}
		_hfEngaged.incrementAndGet(); // M39
		if (hunt.assignedAt() > 0)
		{
			_hfMarchMs.addAndGet(System.currentTimeMillis() - hunt.assignedAt());
			_hfMarchN.incrementAndGet();
		}
		final String engLeader = partyLeaderOf(key);
		recordHuntEvent(hunt, 2, (hunt.epic() ? "epic-engage" : "rb-engage") + (engLeader == null ? "" : " by " + engLeader));
		LOGGER.info("BotAi " + (hunt.epic() ? "epic-engage" : "rb-engage") + ": party=" + key + " fights " + hunt.name());
	}

	/** Does any hot bot of this party target the boss right now? */
	private static boolean partyTargetsBoss(long key, int bossId)
	{
		for (Map.Entry<Long, Player> he : hotBots().entrySet())
		{
			final Player hp = he.getValue();
			if ((hp == null) || (hp.getTarget() == null))
			{
				continue;
			}
			if ((hp.getTarget().getId() == bossId) && (LivingBotAdapter.partyKeyOf(hp, he.getKey()) == key))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * M13: the engine's errand planner pulls hunting-party members out one by
	 * one and the quorum dies at the boss's door. Re-join online snapshot
	 * members who are not held by another party (max 2 per pass, no stampede).
	 */
	private static void rejoinPass(long key, Hunt hunt, long now)
	{
		if (hunt.members().isEmpty())
		{
			return;
		}
		final Party carry = findCarry(key);
		if (carry == null)
		{
			return;
		}
		final java.util.Set<Long> current = new java.util.HashSet<>();
		for (Player m : carry.getMembers())
		{
			current.add(Long.valueOf(m.getObjectId()));
		}
		if (current.size() >= hunt.members().size())
		{
			return;
		}
		final java.util.Set<Long> online = new java.util.HashSet<>();
		final java.util.Set<Long> elsewhere = new java.util.HashSet<>();
		for (Map.Entry<Long, Player> oe : hotBots().entrySet())
		{
			final Player op = oe.getValue();
			if ((op == null) || !op.isOnline() || op.isDead())
			{
				continue;
			}
			online.add(Long.valueOf(op.getObjectId()));
			if ((op.getParty() != null) && (op.getParty() != carry))
			{
				elsewhere.add(Long.valueOf(op.getObjectId()));
			}
		}
		for (Long rid : com.livingworlds.botai.director.RbPlan.stabilizeRecruits(hunt.members(), current, online, elsewhere, 2))
		{
			// M33: a recruit that silently failed to join three times is
			// left alone for a while.
			if (!_rbLedger.rejoinBlocked(rid.longValue(), now))
			{
				tryRejoinRecruit(key, hunt, rid.longValue(), carry, now);
			}
		}
	}

	/** The live engine party currently carrying this hunt key, if any. */
	private static Party findCarry(long key)
	{
		for (Map.Entry<Long, Player> ce : hotBots().entrySet())
		{
			final Player cp = ce.getValue();
			if ((cp != null) && (LivingBotAdapter.partyKeyOf(cp, ce.getKey()) == key) && (cp.getParty() != null))
			{
				return cp.getParty();
			}
		}
		return null;
	}

	/** Join one recruit back into the carry party and bookkeep the M33 outcome. */
	private static void tryRejoinRecruit(long key, Hunt hunt, long rid, Party carry, long now)
	{
		for (Map.Entry<Long, Player> re : hotBots().entrySet())
		{
			final Player rp = re.getValue();
			if ((rp != null) && (rp.getObjectId() == rid) && (rp.getParty() == null))
			{
				rp.joinParty(carry);
				if (rp.getParty() == carry)
				{
					_rbLedger.noteRejoinOk(rid);
					LOGGER.info("BotAi rb-hunt: party=" + key + " re-joins " + rp.getName() + " for " + hunt.anchorKey());
				}
				else if (_rbLedger.noteRejoinFailed(rid, now))
				{
					// M33: joinParty is void — verify the outcome. The
					// unconditional log claimed 57 re-joins for party
					// 268474819 while nothing ever changed.
					LOGGER.warning("BotAi rb-hunt: party=" + key + " recruit " + rp.getName() + " failed to re-join x3 for " + hunt.anchorKey() + " — backing off 5min");
				}
				break;
			}
		}
	}

	/** F2/M37 lifecycle: the ledger applies the state, this applies the effects. */
	private static void endHunt(long key, Hunt hunt, long now, Map<Long, java.util.Set<Long>> liveMembers, java.util.List<Object[]> huntMigrations)
	{
		final boolean bossDead = hunt.epic() ? !epicAliveCheck(hunt) : !rbAliveCheck(hunt);
		final boolean seen = partySeen(key);
		final com.livingworlds.botai.director.RbHuntLedger.End end = _rbLedger.end(key, hunt, seen, bossDead, seen && partyAllDead(key), now, liveMembers);
		switch (end.outcome())
		{
			case MIGRATE:
				huntMigrations.add(new Object[] { end.migrateTo(), hunt });
				_hfMigrated.incrementAndGet(); // M39
				LOGGER.info("BotAi rb-hunt: party=" + key + " dissolved, hunt migrated to party=" + end.migrateTo() + " (" + hunt.anchorKey() + ")");
				break;
			case DROP_ORPHAN:
				_hfDropped.incrementAndGet(); // M39
				// M19: hunt over — members may go engine-cold again.
				pinHuntMembers(hunt.members(), false);
				LOGGER.info("BotAi rb-hunt: party=" + key + " dissolved, hunt dropped (" + hunt.anchorKey() + ")");
				break;
			case CLOSE_NO_CREDIT:
				_hfClosed.incrementAndGet(); // M39
				pinHuntMembers(hunt.members(), false);
				LOGGER.info("BotAi rb-hunt: party=" + key + " closed, boss slain elsewhere (" + hunt.anchorKey() + ")");
				break;
			case CREDIT_KILL:
				_hfKilled.incrementAndGet(); // M39
				recordHuntEvent(hunt, 3, (hunt.epic() ? "epic-kill" : "rb-kill") + leaderSuffix(key));
				LOGGER.info("BotAi " + (hunt.epic() ? "epic-kill" : "rb-kill") + ": party=" + key + " slew " + hunt.name() + " (" + hunt.anchorKey() + ")");
				break;
			case WIPE_BENCH:
				_hfWiped.incrementAndGet(); // M39
				recordHuntEvent(hunt, 2, (hunt.epic() ? "epic-wipe" : "rb-wipe") + leaderSuffix(key));
				LOGGER.info("BotAi rb-hunt: party=" + key + " wiped on " + hunt.anchorKey() + ", benched 1h");
				break;
			case EXPIRE_IDLE:
				_hfExpiredIdle.incrementAndGet(); // M39
				recordHuntEvent(hunt, 2, (hunt.epic() ? "epic-expire" : "rb-expire") + " idle");
				pinHuntMembers(hunt.members(), false);
				LOGGER.info("BotAi rb-hunt: party=" + key + " never reached " + hunt.anchorKey() + " within " + BotAiConfig.RB_HUNT_ENGAGE_DEADLINE_MIN + "min — hunt expired, boss benched 10min");
				break;
			case EXPIRE_STALE:
				_hfExpiredStale.incrementAndGet(); // M39
				recordHuntEvent(hunt, 2, (hunt.epic() ? "epic-expire" : "rb-expire") + " stale");
				pinHuntMembers(hunt.members(), false);
				LOGGER.info("BotAi rb-hunt: party=" + key + " fight on " + hunt.anchorKey() + " ran past " + BotAiConfig.RB_HUNT_TOTAL_CAP_MIN + "min — hunt expired, boss benched 1h");
				break;
			default:
				break;
		}
	}

	/** Wi 5.7: one war_event row per hunt lifecycle step (dashboard boss feed). */
	private static void recordHuntEvent(Hunt hunt, int severity, String note)
	{
		if (_warEvents != null)
		{
			_warEvents.record(hunt.epic() ? "EPIC" : "RAID_BOSS", null, null, null, null, severity, hunt.name(), note);
		}
	}

	/** " by <leader>" for war_event notes, empty when the leader is gone. */
	private static String leaderSuffix(long key)
	{
		final String leader = partyLeaderOf(key);
		return leader == null ? "" : " by " + leader;
	}

	/**
	 * Hunt coordinates go stale the moment a boss moves — refresh from the
	 * live npc every tick so chunked travel walks at the boss, not at its
	 * assignment-time position (evidence: distance to Queen Ant grew +2k/min
	 * while the bot was walking).
	 */
	private static void refreshHuntCoordinates()
	{
		for (Map.Entry<Long, Hunt> hEntry : _rbLedger.entries().entrySet())
		{
			final Hunt updated = refreshedHunt(hEntry.getValue());
			if (updated != null)
			{
				_rbLedger.refresh(hEntry.getKey().longValue(), updated);
			}
		}
	}

	/** The hunt with live boss coordinates/name, or null when the boss is gone. */
	private static Hunt refreshedHunt(Hunt h)
	{
		if (h.epic())
		{
			for (org.l2jmobius.gameserver.model.WorldObject wo : World.getInstance().getVisibleObjects())
			{
				if ((wo instanceof org.l2jmobius.gameserver.model.actor.instance.GrandBoss gb) && (gb.getId() == h.bossId()) && !gb.isDead())
				{
					return new Hunt(h.bossId(), h.anchorKey(), gb.getName(), h.level(), gb.getX(), gb.getY(), gb.getZ(), true, h.members(), h.assignedAt());
				}
			}
		}
		else
		{
			final var sp = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns().get(h.bossId());
			final var n = (sp != null) ? sp.getLastSpawn() : null;
			if ((n != null) && !n.isDead())
			{
				return new Hunt(h.bossId(), h.anchorKey(), n.getName(), h.level(), n.getX(), n.getY(), n.getZ(), false, h.members(), h.assignedAt());
			}
		}
		return null;
	}

	/** Alive hunt targets: grand bosses from the world (Wi 4.3) + lower-band RB spawns. */
	private static java.util.List<Object[]> scanAliveTargets()
	{
		final java.util.List<Object[]> aliveTargets = new java.util.ArrayList<>();
		if (BotAiConfig.EPIC_HUNT_ENABLED)
		{
			scanEpics(aliveTargets);
		}
		if (BotAiConfig.RB_HUNT_ENABLED)
		{
			scanRbSpawns(aliveTargets);
		}
		return aliveTargets;
	}

	private static void scanEpics(java.util.List<Object[]> aliveTargets)
	{
		_epicIds.clear();
		for (org.l2jmobius.gameserver.model.WorldObject wo : World.getInstance().getVisibleObjects())
		{
			if (wo instanceof org.l2jmobius.gameserver.model.actor.instance.GrandBoss gb)
			{
				// M21: scripted-entrance epics are unreachable on foot.
				if (com.livingworlds.botai.config.BotAiConfig.EPIC_UNREACHABLE.contains(Integer.valueOf(gb.getId())))
				{
					continue;
				}
				_epicIds.add(Integer.valueOf(gb.getId()));
				if (!gb.isDead())
				{
					aliveTargets.add(new Object[] { gb.getId(), "epic-" + gb.getId(), gb.getName(), Integer.valueOf(gb.getLevel()), Integer.valueOf(gb.getX()), Integer.valueOf(gb.getY()), Integer.valueOf(gb.getZ()), Boolean.TRUE });
				}
			}
		}
	}

	private static void scanRbSpawns(java.util.List<Object[]> aliveTargets)
	{
		final var spawns = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns();
		for (Map.Entry<Integer, org.l2jmobius.gameserver.model.spawns.Spawn> e : spawns.entrySet())
		{
			final int bossId = e.getKey().intValue();
			final var npc = e.getValue().getLastSpawn();
			if ((npc == null) || npc.isDead())
			{
				continue;
			}
			final int level = e.getValue().getTemplate().getLevel();
			if ((level < 20) || (level > 76))
			{
				continue; // mass PvP band (§9.1)
			}
			aliveTargets.add(new Object[] { Integer.valueOf(bossId), "rb-" + bossId, npc.getName(), Integer.valueOf(level), Integer.valueOf(npc.getX()), Integer.valueOf(npc.getY()), Integer.valueOf(npc.getZ()), Boolean.FALSE });
		}
	}

	/** Assignment pass: the ledger filters and creates, this applies pins/feeds/logs. */
	private static void assignPass(long now, Map<Long, com.livingworlds.botai.director.RbPlan.PartyRef> refs, Map<Long, java.util.Set<Long>> liveMembers, java.util.List<Object[]> aliveTargets)
	{
		int concurrent = _rbLedger.size();
		for (Object[] t : aliveTargets)
		{
			if (concurrent >= BotAiConfig.RB_HUNT_MAX_CONCURRENT)
			{
				break;
			}
			final int bossId = (Integer) t[0];
			final String key = (String) t[1];
			final String name = (String) t[2];
			final int level = (Integer) t[3];
			final boolean epic = (Boolean) t[7];
			// M36: a boss camped in a foreign zerg grinds hunt parties down
			// before the DPS race is won — park it for this window.
			final int foreign = foreignPartiesNear((Integer) t[4], (Integer) t[5]);
			if (_rbLedger.benched(key, now) || com.livingworlds.botai.director.RbPlan.zergBlocked(foreign, BotAiConfig.RB_ZERG_PARTIES))
			{
				continue;
			}
			final int cap = epic ? BotAiConfig.EPIC_MAX_PARTIES : BotAiConfig.RB_HUNT_MAX_PARTIES;
			final int radius = epic ? BotAiConfig.EPIC_HUNT_RADIUS : BotAiConfig.RB_HUNT_RADIUS;
			final com.livingworlds.botai.director.RbPlan.RbTarget target = new com.livingworlds.botai.director.RbPlan.RbTarget(bossId, name, level, (Integer) t[4], (Integer) t[5], (Integer) t[6]);
			for (com.livingworlds.botai.director.RbHuntLedger.Assignment as : _rbLedger.assign(now, target, key, epic, cap, radius, refs, liveMembers, _claims.holderParties(now)))
			{
				applyAssignment(key, name, level, epic, as);
				concurrent++;
			}
		}
	}

	/**
	 * Foreign (non-hunting) parties within 4k of the live boss position.
	 * M47: engine cold raid parties out-raced our hunts to the boss (83/192
	 * bosses dead within one boot hour, all our funnels closing "slain
	 * elsewhere") — they are invisible to hotBots(), so the M36 block never
	 * fired for them. Every world player outside the living population counts:
	 * engine phantoms and real players alike; our own hunting parties do not.
	 */
	private static int foreignPartiesNear(int x, int y)
	{
		final java.util.Set<Long> foreign = new java.util.HashSet<>();
		final java.util.Collection<Player> world = org.l2jmobius.gameserver.model.World.getInstance().getPlayers();
		for (Player fp : world)
		{
			if ((fp == null) || !fp.isOnline() || fp.isDead() || (fp.getParty() == null))
			{
				continue;
			}
			final long dx = fp.getX() - x;
			final long dy = fp.getY() - y;
			if ((dx * dx + dy * dy) >= 16_000_000L) // 4000 units
			{
				continue;
			}
			final long fpk = Long.valueOf(fp.getParty().getLeader().getObjectId()).longValue();
			if (_rbLedger.active(fpk))
			{
				continue;
			}
			foreign.add(Long.valueOf(fpk));
		}
		return foreign.size();
	}

	/** Effects of one fresh assignment: gauge, hot pin, war_event feed, log line. */
	private static void applyAssignment(String key, String name, int level, boolean epic, com.livingworlds.botai.director.RbHuntLedger.Assignment as)
	{
		_hfAssigned.incrementAndGet(); // M39
		// M19: marchers stay engine-hot for the whole hunt.
		pinHuntMembers(as.hunt().members(), true);
		if (_warEvents != null)
		{
			// Wi 5.7 monitoring: full boss lifecycle in war_event
			// (assign -> engage -> kill/wipe), not just the kill.
			// spot = boss NAME (anchor keys like rb-25092 read as ids
			// on the dashboard); note carries the party leader.
			final Integer size = partySizeOf(as.partyKey());
			recordHuntEvent(as.hunt(), size == null ? 2 : size, (epic ? "epic-assign" : "rb-assign") + leaderSuffix(as.partyKey()));
		}
		LOGGER.info("BotAi rb-hunt: party=" + as.partyKey() + " assigned " + key + " (" + name + ", lv" + level + ")" + (as.slotOnBoss() == 1 ? " single" : " contested"));
	}

	/**
	 * Wi 4.3 stand lever: the engine keeps grand bosses dormant at boot
	 * (status 0 — their AI scripts wait for triggers that never come on a
	 * headless stand). Spawn the nine grandboss_data rows directly so the
	 * epic scheduler has live targets. Dev stand only (ini-gated).
	 */
	private static void spawnStandEpics()
	{
		if (!BotAiConfig.EPIC_HUNT_ENABLED || !BotAiConfig.EPIC_STAND_SPAWN)
		{
			return;
		}
		final String sql = "SELECT boss_id, loc_x, loc_y, loc_z, heading FROM grandboss_data";
		try (java.sql.Connection c = org.l2jmobius.commons.database.DatabaseFactory.getConnection(); java.sql.Statement st = c.createStatement(); java.sql.ResultSet rs = st.executeQuery(sql))
		{
			int spawned = 0;
			while (rs.next())
			{
				try
				{
					final var template = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(rs.getInt("boss_id"));
					if (template == null)
					{
						continue;
					}
					final var spawn = new org.l2jmobius.gameserver.model.spawns.Spawn(template);
					spawn.setXYZ(rs.getInt("loc_x"), rs.getInt("loc_y"), rs.getInt("loc_z"));
					spawn.setHeading(rs.getInt("heading"));
					spawn.setAmount(1);
					final var npc = spawn.doSpawn();
					if (npc != null)
					{
						spawn.init();
						spawned++;
					}
				}
				catch (Throwable t)
				{
					LOGGER.warning("BotAi stand epic spawn failed for boss " + rs.getInt("boss_id") + ": " + t);
				}
			}
			LOGGER.info("BotAi stand: spawned " + spawned + " grand boss(es) for epic hunts");
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi stand epic spawn query failed: " + t);
		}
	}

	/** Grand boss still spawned and alive in the world? */
	private static boolean epicAliveCheck(Hunt hunt)
	{
		if (!hunt.epic())
		{
			return false; // not an epic — the RB check decides
		}
		return _epicIds.contains(hunt.bossId());
	}

	/** Raid boss still spawned and alive? */
	private static boolean rbAliveCheck(Hunt hunt)
	{
		if (hunt.epic())
		{
			return false;
		}
		final var spawn = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns().get(hunt.bossId());
		final var npc = (spawn != null) ? spawn.getLastSpawn() : null;
		return (npc != null) && !npc.isDead();
	}

	/**
	 * Wi 4.5 stand lever: the council's first war never fired (empty chests —
	 * honest veto), so mass battles have no ACTIVE war to ride. Prime two
	 * engine clans the deterministic map fills, dev stand only.
	 */
	private static void standWarPrimer()
	{
		if (!BotAiConfig.MASS_BATTLE_ENABLED || !BotAiConfig.STAND_CLANS || !BotAiConfig.MASS_STAND_PRIME)
		{
			return;
		}
		try
		{
			final java.util.List<Integer> ids = new java.util.ArrayList<>();
			for (org.l2jmobius.gameserver.model.clan.Clan c : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans())
			{
				ids.add(c.getId());
			}
			java.util.Collections.sort(ids);
			_standClanIds = ids;
			if (ids.size() >= 2)
			{
				final int a = ids.get(0);
				final int b = ids.get(1);
				final var ca = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(a);
				if ((ca != null) && !ca.isAtWarWith(org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(b)))
				{
					org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().storeClanWars(a, b);
					LOGGER.info("BotAi stand: primed war " + a + " vs " + b + " for mass battles");
				}
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi stand war primer failed: " + t);
		}
	}

	static String nearestAnchorName(int x, int y)
	{
		String best = null;
		long bestD = Long.MAX_VALUE;
		for (com.livingworlds.botai.mind.Anchor a : _allAnchors)
		{
			final long d = (long) java.lang.Math.hypot(a.x() - x, a.y() - y);
			if (d < bestD)
			{
				bestD = d;
				best = a.name();
			}
		}
		return best;
	}

	static com.livingworlds.botai.mind.Anchor anchorByName(String name)
	{
		for (com.livingworlds.botai.mind.Anchor a : _allAnchors)
		{
			if (a.name().equals(name))
			{
				return a;
			}
		}
		return null;
	}

	static int standClanOf(long botId)
	{
		if (_standClanIds.isEmpty())
		{
			return 0;
		}
		return _standClanIds.get((int) Math.floorMod(botId, _standClanIds.size()));
	}

	/** Wi 4.5 (§12.5): officer rally tick — call, assemble, start, outcome. */
	/** Wi 4.10: when the anchor reached the bench (for retry-TTL). */
	static final java.util.concurrent.ConcurrentHashMap<String, Long> ANCHOR_BENCH_AT = new java.util.concurrent.ConcurrentHashMap<>();
	/** Wi 4.10: async geo healer core + fix queue + adapter registry. */
	static com.livingworlds.botai.director.GeoHealer _geoHealer;

	/** 48h-soak fix: a demoted bot is benched from keep-warm for a while —
	 * re-heating it in the same minute recreated the churn war (25 heat/min
	 * vs 25 demote/min) that parked ~800 phantoms in engine memory. */
	private static final java.util.concurrent.ConcurrentHashMap<Integer, Long> _botDemoteAt = new java.util.concurrent.ConcurrentHashMap<>();
	static final java.util.concurrent.ConcurrentLinkedQueue<long[]> _geoFixQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
	static final java.util.concurrent.ConcurrentHashMap<Integer, LivingBotAdapter> _geoAdapters = new java.util.concurrent.ConcurrentHashMap<>();
	static long _geoSeen;
	private static long _geoFixed;

	private static void massBattleTick()
	{
		if (!BotAiConfig.MASS_BATTLE_ENABLED || !massWindowOpen())
		{
			return;
		}
		try
		{
			final long now = System.currentTimeMillis();
			final com.livingworlds.botai.director.MassState ms = _mass;
			if (ms == null)
			{
				massCallPass(now);
			}
			else if (!ms.active)
			{
				massAssembly(ms, now);
			}
			else if (now > ms.startMs + BotAiConfig.MASS_BATTLE_WINDOW_MIN * 60_000L)
			{
				massBattleEnd(ms, now);
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi mass tick failed: " + t);
			t.printStackTrace();
		}
	}

	/** Wi 4.8 §9.5: массовые события наблюдаемы — только в прайм. */
	private static boolean massWindowOpen()
	{
		if (!BotAiConfig.ACTIVITY_WINDOWS_ENABLED || (_windows == null))
		{
			return true;
		}
		final int hour = java.time.LocalTime.now().getHour();
		if (_windows.massAllowed(hour))
		{
			return true;
		}
		if (_mass == null)
		{
			LOGGER.info("BotAi windows: mass events blocked (hour=" + hour + ", " + (_windows.classify(hour) == com.livingworlds.botai.director.ActivityWindows.NIGHT ? "night" : "day") + ")");
		}
		return false;
	}

	/** Muster phase: start the battle once both sides are up, cancel on a no-show. */
	private static void massAssembly(com.livingworlds.botai.director.MassState ms, long now)
	{
		if (com.livingworlds.botai.director.MassPlan.battleStart(ms.assembledA.size(), ms.assembledB.size(), java.util.List.of(0), java.util.List.of(0)))
		{
			ms.active = true;
			ms.startMs = now;
			LOGGER.info("BotAi mass: battle START " + ms.clanA + " vs " + ms.clanB + " at " + ms.rally + " (" + ms.assembledA.size() + "v" + ms.assembledB.size() + ", assembly " + ((now - ms.callMs) / 1000L) + "s)");
			for (Player b : hotBots().values())
			{
				final int c = standClanOf(botIdOf(b));
				if ((c == ms.clanA) || (c == ms.clanB))
				{
					b.sendMessage("[Война] Фронт " + ms.rally + ": в бой!");
				}
			}
		}
		else if (now > ms.callMs + (BotAiConfig.ASSEMBLY_GRACE_MIN + 5) * 60_000L)
		{
			LOGGER.info("BotAi mass: assembly cancelled — " + (ms.assembledA.size() < ms.assembledB.size() ? ms.clanA : ms.clanB) + " did not muster (" + ms.assembledA.size() + "v" + ms.assembledB.size() + ")");
			_massLastEnd.put(ms.pairKey, now);
			_mass = null;
		}
	}

	/** Window over: tally the losses, pay the mercenaries, cool the pair off. */
	private static void massBattleEnd(com.livingworlds.botai.director.MassState ms, long now)
	{
		final int w = com.livingworlds.botai.director.MassPlan.winner(ms.deathsA, ms.deathsB);
		if (_warEvents != null)
		{
			_warEvents.record("MASS_BATTLE", null, ms.clanA, ms.clanB, w == 1 ? ms.clanA : (w == 2 ? ms.clanB : null), ms.assembledA.size() + ms.assembledB.size(), ms.rally, "losses " + ms.deathsA + ":" + ms.deathsB);
		}
		LOGGER.info("BotAi mass: battle OVER " + ms.clanA + " vs " + ms.clanB + " at " + ms.rally + ", losses " + ms.deathsA + ":" + ms.deathsB + ", winner=" + (w == 0 ? "none" : w));
		settleMercenaries(ms);
		_massLastEnd.put(ms.pairKey, now);
		_mass = null;
	}

	/** §8.5: the war chest pays the winner-side contract, real adena per merc. */
	private static void settleMercenaries(com.livingworlds.botai.director.MassState ms)
	{
		if (_mercs == null)
		{
			return;
		}
		final var c = _mercs.newest(System.currentTimeMillis());
		if ((c == null) || (c.clanId != ms.clanA))
		{
			return;
		}
		final java.util.List<Long> mercenaries = _mercs.joinedPlayers(c);
		final long paid = _mercs.settle(c);
		if (paid <= 0)
		{
			return;
		}
		for (Long merc : mercenaries)
		{
			final Player mp = World.getInstance().getPlayer((int) merc.longValue());
			if ((mp != null) && mp.isOnline())
			{
				mp.getInventory().addItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.REWARD, 57, (int) c.reward, mp, null);
				mp.sendMessage("[Наёмники] Контракт #" + c.id + " оплачен: " + c.reward + " адены.");
			}
		}
		LOGGER.info("BotAi merc: contract #" + c.id + " settled, paid " + paid + " adena to " + mercenaries.size() + " mercenar" + (mercenaries.size() == 1 ? "y" : "ies") + " of " + c.clanName);
	}

	private static void massCallPass(long now)
	{
		if (_standClanIds.size() < 2)
		{
			return;
		}
		// parties per clan among hot bots
		final Map<Integer, Integer> partiesPerClan = new java.util.HashMap<>();
		final Map<Long, Integer> partyClan = new java.util.HashMap<>();
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p == null) || !p.isOnline())
			{
				continue;
			}
			final long pk = LivingBotAdapter.partyKeyOf(p, e.getKey());
			final int clan = standClanOf(e.getKey());
			partyClan.putIfAbsent(pk, clan);
		}
		for (int c : _standClanIds)
		{
			partiesPerClan.put(c, 0);
		}
		for (int c : partyClan.values())
		{
			partiesPerClan.merge(c, 1, Integer::sum);
		}
		announceWarPair(partiesPerClan, partyClan, now);
	}

	/** An ACTIVE engine war between two populated clans, past the pair cooldown. */
	private static void announceWarPair(Map<Integer, Integer> partiesPerClan, Map<Long, Integer> partyClan, long now)
	{
		for (int a : _standClanIds)
		{
			final var ca = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(a);
			if (ca == null)
			{
				continue;
			}
			for (int b : _standClanIds)
			{
				if ((b <= a) || !ca.isAtWarWith(org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(b)))
				{
					continue;
				}
				if (com.livingworlds.botai.director.MassPlan.shouldCall(true, partiesPerClan.getOrDefault(a, 0), partiesPerClan.getOrDefault(b, 0), now, _massLastEnd, a, b))
				{
					announceMassCall(a, b, partiesPerClan, partyClan, now);
					return;
				}
			}
		}
	}

	/** Front: per-anchor clan party counts from the presence registry. */
	private static Map<String, int[]> countFront(int a, int b, Map<Long, Integer> partyClan, long now)
	{
		final Map<String, int[]> front = new java.util.HashMap<>();
		final var snap = _presence.snapshot(now);
		for (Map.Entry<Long, String> z : snap.anchorByParty().entrySet())
		{
			final int c = partyClan.getOrDefault(z.getKey(), 0);
			if ((c != a) && (c != b))
			{
				continue;
			}
			final int[] sides = front.computeIfAbsent(z.getValue(), k -> new int[]
			{
				0, 0
			});
			sides[c == a ? 0 : 1]++;
		}
		return front;
	}

	private static void announceMassCall(int a, int b, Map<Integer, Integer> partiesPerClan, Map<Long, Integer> partyClan, long now)
	{
		final Map<String, int[]> front = countFront(a, b, partyClan, now);
		final var rally = com.livingworlds.botai.director.MassPlan.pickRally(front, front.keySet());
		com.livingworlds.botai.mind.Anchor ra = null;
		for (com.livingworlds.botai.mind.Anchor an : _anchors)
		{
			if (an.name().equals(rally))
			{
				ra = an;
				break;
			}
		}
		final String rallyKey = ra != null ? ra.name() : _anchors.get(0).name();
		final com.livingworlds.botai.mind.Anchor use = ra != null ? ra : _anchors.get(0);
		_mass = new com.livingworlds.botai.director.MassState(com.livingworlds.botai.director.MassPlan.pairKey(a, b), a, b, rallyKey, use.x(), use.y(), use.z(), now);
		LOGGER.info("BotAi mass: clan " + a + " calls clan " + b + " to " + rallyKey + " (front " + partiesPerClan.getOrDefault(a, 0) + "v" + partiesPerClan.getOrDefault(b, 0) + ")");
		if (_mercs != null)
		{
			final var contract = _mercs.publish(a, org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(a) != null ? org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(a).getName() : String.valueOf(a), now);
			if (contract != null)
			{
				LOGGER.info("BotAi merc: clan " + a + " hires mercenaries, reward " + contract.reward + " adena (chest " + _mercs.chestOf(a) + ")");
			}
		}
		for (Player p : hotBots().values())
		{
			final int c = standClanOf(botIdOf(p));
			if ((c == a) || (c == b))
			{
				p.sendMessage("[Война] Сбор клана у " + rallyKey + "!");
			}
		}
	}

	/**
	 * F2: does any hot bot still carry this party key? A dissolved party
	 * orphans its hunt — except the leader himself (A-fix: his objectId is
	 * the hunt key, and he carries it after the party breaks).
	 */
	private static boolean partySeen(long partyKey)
	{
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p != null) && ((LivingBotAdapter.partyKeyOf(p, e.getKey()) == partyKey) || (p.getObjectId() == partyKey)))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean partyAllDead(long partyKey)
	{
		boolean seen = false;
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p == null) || (LivingBotAdapter.partyKeyOf(p, e.getKey()) != partyKey))
			{
				continue;
			}
			seen = true;
			if (!p.isDead())
			{
				return false;
			}
		}
		return seen;
	}

	/** Wi 4.10: execute queued geo fixes on the BotAi scheduler thread (player access is safe there). */
	private static void healDrain()
	{
		if (!BotAiConfig.GEO_HEALER_ENABLED)
		{
			return;
		}
		for (long[] f; (f = _geoFixQueue.poll()) != null;)
		{
			final LivingBotAdapter a = _geoAdapters.get((int) f[0]);
			if (a == null)
			{
				continue;
			}
			final com.livingworlds.botai.director.GeoAction act = com.livingworlds.botai.director.GeoAction.values()[(int) f[1]];
			try
			{
				if (act == com.livingworlds.botai.director.GeoAction.NUDGE)
				{
					a.geoNudge();
					_geoFixed++;
				}
				else if (act == com.livingworlds.botai.director.GeoAction.TELEPORT_SAFE)
				{
					if (BotAiConfig.GEO_HEALER_TELEPORT)
					{
						a.geoTeleport();
						_geoFixed++;
					}
				}
				else if (act == com.livingworlds.botai.director.GeoAction.DEMOTE)
				{
					a.geoDemote();
					_geoFixed++;
					_botDemoteAt.put((int) a.botId(), System.currentTimeMillis());
				}
			}
			catch (Throwable t)
			{
				LOGGER.warning("BotAi geo: fix failed (" + act + "): " + t);
			}
		}
	}

	private static void keepWarmTick()
	{
		if (!BotAiConfig.STAND_KEEP_WARM || (_roster == null))
		{
			return;
		}
		try
		{
			// Composition guard: the measure tool (test module, engine side)
			// picks solo hunting bots with no level floor — with a 1000-bot
			// cold population its 500 hot slots filled with level-1..9
			// organics farming Gremlins while the mature seed sat cold.
			// Cool live newborns; the loop below refills with mature hunters.
			int evicted = 0;
			for (Map.Entry<Long, Player> e : hotBots().entrySet())
			{
				final Player p = e.getValue();
				if ((p != null) && (p.getLevel() < BotAiConfig.KEEP_WARM_MIN_LEVEL))
				{
					org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().setBotHot(p.getName(), false, msg -> LOGGER.warning("BotAi keep-warm: " + msg));
					evicted++;
				}
			}
			if (evicted > 0)
			{
				LOGGER.info("BotAi keep-warm: cooled " + evicted + " hot newborn(s) under level " + BotAiConfig.KEEP_WARM_MIN_LEVEL);
			}
			final java.util.Set<Long> hot = hotBots().keySet();
			int rehot = 0;
			final long benchFloor = System.currentTimeMillis() - (BotAiConfig.GEO_DEMOTE_BENCH_MIN * 60_000L);
			_botDemoteAt.values().removeIf(at -> at < benchFloor);
			try (java.sql.Connection c = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
				java.sql.Statement st = c.createStatement();
				java.sql.ResultSet rs = st.executeQuery("SELECT id, name FROM living_population_bots WHERE zone IS NOT NULL AND level>=17 AND (name LIKE 'Seed%' OR activity='hunting') ORDER BY CASE WHEN name LIKE 'Seed%' THEN 0 ELSE 1 END, id"))
			{
				while ((rehot < 25) && rs.next())
				{
					final long id = rs.getLong(1);
					if (hot.contains(id) || (_botDemoteAt.get((int) id) != null))
					{
						continue; // already live, or benched after a geo demote
					}
					final String name = rs.getString(2);
					org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().setBotHot(name, true, msg -> LOGGER.warning("BotAi keep-warm: " + msg));
					rehot++;
				}
			}
			if (rehot > 0)
			{
				LOGGER.info("BotAi keep-warm: re-hot " + rehot + " cooled bot(s), roster=" + hot.size());
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi keep-warm failed: " + t);
		}
	}

	/**
	 * Wi 3.4: sense clans from the engine, aggregate our grudges per clan
	 * pair, and run WAR_REVIEW through the council when §7.2 fires. Runs on
	 * the exporter thread every 5th tick (5 minutes); never throws.
	 */
	/** Wi 5.8: collect trigger facts and wake cold bots through the public API. */
	private static void hotTriggersTick()
	{
		try
		{
			final HotFacts facts = collectHotFacts();
			if (_hotTriggers == null)
			{
				_hotTriggers = new com.livingworlds.botai.director.HotTriggers(BotAiConfig.HOT_TRIGGER_BUDGET);
			}
			for (com.livingworlds.botai.director.HotTriggers.HotRequest r : _hotTriggers.decide(facts.f, System.currentTimeMillis()))
			{
				final String reply = org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().setBotHot(r.bot, true, msg ->
				{
				});
				if ((reply == null) || reply.isEmpty() || reply.startsWith("Now hot"))
				{
					LOGGER.info("BotAi hot: reason=" + r.reason + " bot=" + r.bot + (reply == null ? "" : " (" + reply + ")"));
					_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.GOAL_CHANGE, 0, 0, 0));
				}
				else
				{
					LOGGER.warning("BotAi hot: reason=" + r.reason + " bot=" + r.bot + " rejected: " + reply);
				}
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi hot triggers tick failed: " + t);
		}
	}

	private static HotFacts collectHotFacts()
	{
		final HotFacts out = new HotFacts();
		// KPI_TOPUP: the director's last snapshot vs the KPI target floor
		final double target = BotAiConfig.KPI_PVP_INCIDENTS_PER_HOUR * BotAiConfig.KPI_TOPUP_FLOOR;
		if (_lastIncidentsPerHour < target)
		{
			out.f.kpiStarved = true;
			out.f.kpiTopupBots = coldHuntingBots(20);
		}
		// WAR_RESERVE: an active officer call short of hot parties
		if ((_mass != null) && !_mass.assembledA.isEmpty() && ((countOf(_mass.assembledA) + countOf(_mass.assembledB)) < BotAiConfig.MASS_BATTLE_MIN_PARTIES))
		{
			out.f.warCallShortage = BotAiConfig.MASS_BATTLE_MIN_PARTIES - (countOf(_mass.assembledA) + countOf(_mass.assembledB));
			out.f.warReserveBots = coldHuntingBots(5);
		}
		return out;
	}

	private static int countOf(java.util.Set<Long> s)
	{
		return s == null ? 0 : s.size();
	}

	/** Cold hunting bots by name (level 45+, not currently hot), for wake-ups. */
	private static java.util.List<String> coldHuntingBots(int limit)
	{
		final java.util.List<String> names = new java.util.ArrayList<>();
		final java.util.Set<String> hot = new java.util.HashSet<>();
		for (Player p : hotBots().values())
		{
			hot.add(p.getName());
		}
		final long nowMs = System.currentTimeMillis();
		if (BotAiConfig.EVENT_LOG_ENABLED)
		{
			try (java.sql.Connection c = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
				java.sql.Statement st = c.createStatement();
				java.sql.ResultSet rs = st.executeQuery("SELECT name, zone FROM living_population_bots WHERE activity='hunting' AND level >= 45 ORDER BY id LIMIT " + (limit * 4)))
			{
				while (rs.next() && (names.size() < limit))
				{
					final String n = rs.getString(1);
					// M38: a cold bot parked on a grinder anchor (cruma zerg ate
					// 37 of 50 window kills) wakes into the same meat grinder —
					// skip it, the next candidate gets the slot instead.
					final String zone = rs.getString(2);
					if ((zone != null) && grinderAnchor(zone, nowMs))
					{
						continue;
					}
					if (!hot.contains(n))
					{
						names.add(n);
					}
				}
			}
			catch (Throwable ignored)
			{
			}
		}
		return names;
	}

	/** Wi 5.3 (§11): farm->chest deposit by greed + compensation to the fallen. */
	static void economyOnKill(Player killer, Player victim)
	{
		try
		{
			if (!BotAiConfig.ECONOMY_ENABLED || (_chests == null))
			{
				return;
			}
			final com.livingworlds.botai.persistence.BotProfile kp = _profiles == null ? null : _profiles.profileOf((int) botIdOf(killer), killer.getName());
			final double greed = kp == null ? 0.5 : kp.greed();
			final long deposit = com.livingworlds.botai.economy.EconomyFlow.farmShare(2000, greed, BotAiConfig.CHEST_SHARE_MIN, BotAiConfig.CHEST_SHARE_MAX);
			final int kc = standClanOf(botIdOf(killer));
			_chests.add(kc, deposit);
			LOGGER.info("BotAi econ: clan " + kc + " +" + deposit + " (farm share, greed=" + String.format("%.2f", greed) + ")");
			final int vc = standClanOf(botIdOf(victim));
			final long comp = com.livingworlds.botai.economy.EconomyFlow.compensation(victim.getLevel(), BotAiConfig.COMPENSATION_COST);
			if (com.livingworlds.botai.economy.EconomyFlow.canCompensate(_chests.balance(vc), BotAiConfig.WAR_RESERVE, comp))
			{
				_chests.deduct(vc, comp);
				victim.getInventory().addItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.REWARD, 57, (int) comp, victim, null);
				LOGGER.info("BotAi econ: clan " + vc + " -" + comp + " (compensation to " + victim.getName() + ")");
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi econ tick failed: " + t);
		}
	}

	/** Wi 5.1: append one metrics snapshot to log/BotAi-director.jsonl (10MB rotation). */
	private static void appendDirectorJournal(com.livingworlds.botai.director.WorldMetrics.Snapshot snap)
	{
		try
		{
			synchronized (DIRECTOR_JR_LOCK)
			{
				final java.io.File f = java.nio.file.Path.of("log", "BotAi-director.jsonl").toFile();
				if ((f.length() > 10 * 1024 * 1024) && (_directorJournal != null))
				{
					_directorJournal.close();
					final java.io.File old = new java.io.File(f.getParentFile(), "BotAi-director.jsonl.1");
					if (old.exists())
					{
						old.delete();
					}
					f.renameTo(old);
					_directorJournal = null;
				}
				if (_directorJournal == null)
				{
					f.getParentFile().mkdirs();
					_directorJournal = new java.io.BufferedWriter(new java.io.FileWriter(f, true));
				}
				// Locale.ROOT: under e.g. a ru locale String.format("%.3f") writes
			// "0,000" — a decimal comma that breaks every JSON parser reading
			// the journal (the l2admin page found it first).
			_directorJournal.write("{\"ts\":" + System.currentTimeMillis() + ",\"gini\":" + String.format(java.util.Locale.ROOT, "%.3f", snap.gini) + ",\"clans\":" + snap.clanPower.length + ",\"incPh\":" + snap.incidentsPerHour + ",\"pk24\":" + snap.pkSkirmishes24h + ",\"mass24\":" + snap.massBattles24h + ",\"wars\":" + snap.activeWars + ",\"encounter\":" + String.format(java.util.Locale.ROOT, "%.2f", snap.encounterRate) + ",\"m0\":" + _econM0 + "}");
				_directorJournal.newLine();
				_directorJournal.flush();
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("BotAi director journal failed: " + e.getMessage());
		}
	}

	/** M38: one bot-vs-bot kill — feeds the KPI rate and the grinder map. */
	static void recordKillForKpi(String anchor)
	{
		final long now = System.currentTimeMillis();
		_pvpKillMs.addLast(Long.valueOf(now));
		// hard cap: a runaway world must not grow the window unbounded between
		// director cycles (prune-on-read below keeps it exact anyway)
		while (_pvpKillMs.size() > 10_000)
		{
			_pvpKillMs.pollFirst();
		}
		final java.util.Deque<Long> anchorKills = _anchorKillMs.computeIfAbsent(anchor, k -> new java.util.concurrent.ConcurrentLinkedDeque<>());
		anchorKills.addLast(Long.valueOf(now));
		while (anchorKills.size() > 64)
		{
			anchorKills.pollFirst();
		}
	}

	/** M38: real PvP incidents per the last hour — what actually happened in
	 * the world, not what a vendetta-only event table admits to. */
	private static int pvpIncidentsPerHour(long nowMs)
	{
		int n = 0;
		for (java.util.Iterator<Long> it = _pvpKillMs.iterator(); it.hasNext();)
		{
			final Long ts = it.next();
			if ((ts != null) && (ts.longValue() > nowMs - 3_600_000L))
			{
				n++;
			}
		}
		return n;
	}

	/** M38: an anchor currently grinding bots (recent kill density) — hot
	 * wakes must not deliver cold bots straight into a meat grinder. */
	private static boolean grinderAnchor(String anchor, long nowMs)
	{
		final java.util.Deque<Long> kills = _anchorKillMs.get(anchor);
		if (kills == null)
		{
			return false;
		}
		int recent = 0;
		for (Long ts : kills)
		{
			if ((ts != null) && (ts.longValue() > nowMs - 600_000L))
			{
				recent++;
			}
		}
		return recent >= BotAiConfig.HOT_WAKE_GRINDER_KILLS;
	}

	/** Wi 5.1: L4 world director cycle - metrics snapshot, anti-snowball, swing events (§10). */
	private static void directorTick()
	{
		try
		{
			if (_director == null)
			{
				_director = new com.livingworlds.botai.director.WorldDirector(BotAiConfig.GINI_ALERT, BotAiConfig.EVENTS_MAX_CONCURRENT);
			}
			final int[] pkMassWars = warEventCounts();
			final double[] power = clanPowerVector();
			// Wi 5.3: adena in circulation (m0) = member wallets + clan chests
			final long m0 = walletAdena() + (BotAiConfig.EVENT_LOG_ENABLED ? warChestAdena() : 0L);
			_econM0 = m0;
			// M38: the incident rate is the real kill count of the last hour
			// (pruned in passing; deque stays exact between cycles).
			final long nowMs = System.currentTimeMillis();
			while ((_pvpKillMs.peekFirst() != null) && (_pvpKillMs.peekFirst().longValue() <= nowMs - 3_600_000L))
			{
				_pvpKillMs.pollFirst();
			}
			final int incidents1h = pvpIncidentsPerHour(nowMs);
			final com.livingworlds.botai.director.WorldMetrics.Snapshot snap = new com.livingworlds.botai.director.WorldMetrics.Snapshot(com.livingworlds.botai.director.WorldMetrics.gini(power), power, incidents1h, incidents1h, pkMassWars[0], pkMassWars[1], pkMassWars[2], 0, hotBots().size() / 100.0);
			_lastIncidentsPerHour = incidents1h;
			LOGGER.info("BotAi director: gini=" + String.format("%.2f", snap.gini) + " clans=" + power.length + " inc/h=" + snap.incidentsPerHour + " mass24=" + snap.massBattles24h + " wars=" + snap.activeWars);
			appendDirectorJournal(snap);
			for (com.livingworlds.botai.director.WorldDirector.Action a : _director.decide(snap))
			{
				applyDirectorAction(a);
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi director tick failed: " + t);
		}
	}

	/** 24h war_event totals (pk, mass) + active engine war pairs, straight from MySQL. */
	private static int[] warEventCounts() throws java.sql.SQLException
	{
		int pk = 0, mass = 0, wars = 0;
		if (BotAiConfig.EVENT_LOG_ENABLED)
		{
			try (java.sql.Connection c = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
				java.sql.Statement st = c.createStatement())
			{
				try (java.sql.ResultSet rs = st.executeQuery("SELECT event_type, COUNT(*) FROM war_event WHERE created_at > DATE_SUB(NOW(), INTERVAL 24 HOUR) GROUP BY event_type"))
				{
					while (rs.next())
					{
						final String t = rs.getString(1);
						final int n = rs.getInt(2);
						if ("PK".equals(t))
						{
							pk += n;
						}
						else if ("MASS_BATTLE".equals(t))
						{
							mass += n;
						}
					}
				}
				// engine clan_wars has no status column: a row = an active war pair
				try (java.sql.ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM clan_wars WHERE wantspeace1=0 AND wantspeace2=0"))
				{
					while (rs.next())
					{
						wars = rs.getInt(1);
					}
				}
			}
		}
		return new int[]
		{
			pk, mass, wars
		};
	}

	/** M38: clan power vector from the REAL clans (the stand map saw one
	 * flat clan on this world — gini 0.00 with 27 living clans, the
	 * anti-snowball fully blind). Clanless bots carry no clan power. */
	private static double[] clanPowerVector()
	{
		final java.util.Map<Integer, Integer> counts = new java.util.TreeMap<>();
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			final Player p = e.getValue();
			if ((p != null) && (p.getClanId() > 0))
			{
				counts.merge(Integer.valueOf(p.getClanId()), 1, Integer::sum);
			}
		}
		final double[] power = new double[counts.size()];
		int pi = 0;
		for (Integer n : counts.values())
		{
			power[pi++] = n;
		}
		return power;
	}

	private static long walletAdena()
	{
		long m0 = 0;
		for (Player hp : hotBots().values())
		{
			m0 += hp.getAdena();
		}
		return m0;
	}

	private static long warChestAdena()
	{
		long sum = 0L;
		try (java.sql.Connection c = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.Statement st = c.createStatement();
			java.sql.ResultSet rs = st.executeQuery("SELECT COALESCE(SUM(adena),0) FROM war_chest"))
		{
			while (rs.next())
			{
				sum += rs.getLong(1);
			}
		}
		catch (Throwable ignored)
		{
		}
		return sum;
	}

	private static void applyDirectorAction(com.livingworlds.botai.director.WorldDirector.Action a)
	{
		LOGGER.info("BotAi director: action " + a.type + " clan=" + a.clanId + (a.target.isEmpty() ? "" : " target=" + a.target));
		if (a.type == com.livingworlds.botai.director.WorldDirector.ActionType.THREAT_BRIEF)
		{
			try
			{
				_threatClans.add(Integer.parseInt(a.target));
			}
			catch (NumberFormatException ignored)
			{
			}
		}
	}

	private static void clanSenseTick()
	{
		if (_council == null)
		{
			LOGGER.warning("BotAi council: no council stack (init failed?)");
			return;
		}
		try
		{
			final Map<Long, Player> hot = hotBots();
			LOGGER.info("BotAi council: sense pass (hot=" + hot.size() + ")");
			if (hot.isEmpty())
			{
				return;
			}
			final Map<Integer, java.util.List<Player>> perClan = hotClanSplit(hot);
			if (perClan.size() < 2)
			{
				LOGGER.info("BotAi council: " + perClan.size() + " hot clan(s) in play — waiting");
				return; // no clan politics without at least two clans in play
			}
			// engine clans with facts
			final Map<Integer, org.l2jmobius.gameserver.model.clan.Clan> engineClans = new java.util.HashMap<>();
			for (org.l2jmobius.gameserver.model.clan.Clan c : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans())
			{
				engineClans.put(c.getId(), c);
			}
			writeClansJournal(engineClans);
			final Map<Integer, com.livingworlds.botai.social.ClanBrief.ClanFacts> facts = clanFactsOf(perClan, engineClans);
			foldGrudges(perClan, facts);
			warReviewPass(facts, engineClans, perClan, hot);
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi clan sense failed: " + t);
		}
	}

	/** Stand politics: membership is a deterministic botId->engine-clan
	 * map (wearing the clan in-world corrupted the phantom lifecycle:
	 * roster collapsed 474->13). Engine clans are real; the tag over
	 * the head waits for the module's organic joins (Phase 5). */
	private static Map<Integer, java.util.List<Player>> hotClanSplit(Map<Long, Player> hot)
	{
		// hot botId -> engine data
		final java.util.List<Integer> clanIds = new java.util.ArrayList<>();
		for (org.l2jmobius.gameserver.model.clan.Clan c : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans())
		{
			clanIds.add(c.getId());
		}
		java.util.Collections.sort(clanIds);
		final Map<Integer, java.util.List<Player>> perClan = new java.util.HashMap<>();
		for (Map.Entry<Long, Player> en : hot.entrySet())
		{
			if (clanIds.isEmpty())
			{
				break;
			}
			final int clanId = clanIds.get((int) Math.floorMod(en.getKey(), clanIds.size()));
			perClan.computeIfAbsent(clanId, k -> new java.util.ArrayList<>()).add(en.getValue());
		}
		return perClan;
	}

	/** l2admin resolution: stand priming creates clans with fresh ids
	 * each boot, so clan_data alone cannot name a council_decision row
	 * written this run. Persist the live id->name map next to the
	 * journals (same pattern as LivingPopulation.json). */
	private static void writeClansJournal(Map<Integer, org.l2jmobius.gameserver.model.clan.Clan> engineClans)
	{
		try
		{
			final StringBuilder cj = new StringBuilder("{");
			for (Map.Entry<Integer, org.l2jmobius.gameserver.model.clan.Clan> ce : engineClans.entrySet())
			{
				if (cj.length() > 1)
				{
					cj.append(',');
				}
				cj.append('"').append(ce.getKey()).append("\":\"").append(ce.getValue().getName().replace("\"", "'")).append('"');
			}
			cj.append('}');
			java.nio.file.Path.of("log", "BotAi-clans.json").toFile().getParentFile().mkdirs();
			java.nio.file.Files.write(java.nio.file.Path.of("log", "BotAi-clans.json"), cj.toString().getBytes());
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi: clans map write failed: " + t);
		}
	}

	/** Power = summed member levels / 10, treasury = warehouse adena, wars = engine war+attacker lists. */
	private static Map<Integer, com.livingworlds.botai.social.ClanBrief.ClanFacts> clanFactsOf(Map<Integer, java.util.List<Player>> perClan, Map<Integer, org.l2jmobius.gameserver.model.clan.Clan> engineClans)
	{
		final Map<Integer, com.livingworlds.botai.social.ClanBrief.ClanFacts> facts = new java.util.HashMap<>();
		for (Map.Entry<Integer, java.util.List<Player>> e : perClan.entrySet())
		{
			final org.l2jmobius.gameserver.model.clan.Clan c = engineClans.get(e.getKey());
			if (c == null)
			{
				continue;
			}
			int power = 0;
			for (Player p : e.getValue())
			{
				power += p.getLevel();
			}
			final java.util.Set<Integer> wars = new java.util.HashSet<>(c.getWarList());
			wars.addAll(c.getAttackerList());
			long treasury = 0;
			try
			{
				treasury = c.getWarehouse().getInventoryItemCount(57, 0);
			}
			catch (Throwable ignored)
			{
			}
			facts.put(e.getKey(), new com.livingworlds.botai.social.ClanBrief.ClanFacts(e.getKey(), c.getName(), Math.max(1, power / 10), treasury, wars, new java.util.HashMap<>(), java.util.List.of()));
		}
		return facts;
	}

	/** grudges: DEATH semantics are victim=botId, killer=objectId —
	 * pair every hot victim with every hot killer of the other clan.
	 * Membership is the deterministic map key, NEVER Player.getClanId()
	 * (bots carry no in-world clan since the setClan revert). */
	private static void foldGrudges(Map<Integer, java.util.List<Player>> perClan, Map<Integer, com.livingworlds.botai.social.ClanBrief.ClanFacts> facts)
	{
		for (Map.Entry<Integer, java.util.List<Player>> ea : perClan.entrySet())
		{
			for (Map.Entry<Integer, java.util.List<Player>> eb : perClan.entrySet())
			{
				if (ea.getKey().intValue() == eb.getKey().intValue())
				{
					continue;
				}
				final int sum = grudgeSum(ea.getValue(), eb.getValue());
				if (sum > 0)
				{
					final com.livingworlds.botai.social.ClanBrief.ClanFacts fa = facts.get(ea.getKey());
					if (fa != null)
					{
						fa.grudges().put(eb.getKey(), fa.grudges().getOrDefault(eb.getKey(), 0) + sum);
					}
				}
			}
		}
	}

	private static int grudgeSum(java.util.List<Player> victims, java.util.List<Player> killers)
	{
		int sum = 0;
		for (Player va : victims)
		{
			final int victimBotId = (int) botIdOf(va);
			for (Player kb : killers)
			{
				sum += _grudges == null ? 0 : _grudges.openSeverityFor(victimBotId, kb.getObjectId());
			}
		}
		return sum;
	}

	/** The first enemy this clan may drag to the council this pass: grudge
	 * over threshold, no active war, and the clan owns this minute's slot.
	 * -1 = none (the inner break of the old monolith was exactly this). */
	private static int reviewEnemyOf(com.livingworlds.botai.social.ClanBrief.ClanFacts self, Map<Integer, com.livingworlds.botai.social.ClanBrief.ClanFacts> facts, long senseSlot)
	{
		if ((self.clanId() % 3) != senseSlot)
		{
			return -1;
		}
		for (Map.Entry<Integer, Integer> g : self.grudges().entrySet())
		{
			if ((g.getValue() <= BotAiConfig.WAR_DECLARE_THRESHOLD) || self.warWith().contains(g.getKey()) || !facts.containsKey(g.getKey()))
			{
				continue;
			}
			return g.getKey();
		}
		return -1;
	}

	/** WAR_REVIEW per §7.2: grudge over threshold, no active war.
	 * 48h-soak: stagger the pass — a t=0 burst across every clan hit
	 * the provider with parallel calls (one 429) and burned each
	 * clan's cadence, silencing the council for the whole cooldown. */
	private static void warReviewPass(Map<Integer, com.livingworlds.botai.social.ClanBrief.ClanFacts> facts, Map<Integer, org.l2jmobius.gameserver.model.clan.Clan> engineClans, Map<Integer, java.util.List<Player>> perClan, Map<Long, Player> hot)
	{
		final Map<String, Player> byName = new java.util.HashMap<>();
		for (Player p : hot.values())
		{
			byName.put(p.getName(), p);
		}
		final long senseSlot = (System.currentTimeMillis() / 60_000L) % 3;
		for (com.livingworlds.botai.social.ClanBrief.ClanFacts self : facts.values())
		{
			final int enemyId = reviewEnemyOf(self, facts, senseSlot);
			if (enemyId < 0)
			{
				continue;
			}
			final org.l2jmobius.gameserver.model.clan.Clan engine = engineClans.get(self.clanId());
			final java.util.List<Player> members = perClan.get(self.clanId());
			if ((engine == null) || (members == null))
			{
				continue;
			}
			LOGGER.info("BotAi council: WAR_REVIEW clan=" + engine.getName() + " members=" + members.size() + " grudge=" + self.grudges().get(enemyId) + " vs " + engineClans.get(enemyId).getName());
			final String persona = leaderPersona(engine, byName);
			final var allFacts = new java.util.ArrayList<>(facts.values());
			_council.advise(self.clanId(), "WAR_REVIEW", self, allFacts, members.size(), engine.getLevel(), enemyId, persona)
				.thenAccept(d -> executeCouncil(engine, engineClans.get(enemyId), d));
			// one review per clan per pass — reviewEnemyOf returns only the first eligible enemy
		}
	}
	/** M19 (Lyrithrok lesson): the engine's phantom rotation cools hunt
	 * marchers mid-journey (a bot 2.5k from Core read hot=false in the
	 * dump) while the BotAi tick keeps driving a phantom the engine no
	 * longer simulates — the march silently stalls. Pin the snapshot
	 * members ENGINE-hot for the whole hunt; release at its end. */
	static void pinHuntMembers(java.util.Set<Long> objectIds, boolean hot)
	{
		if ((objectIds == null) || objectIds.isEmpty())
		{
			return;
		}
		for (Player p : hotBots().values())
		{
			if ((p != null) && p.isOnline() && objectIds.contains(Long.valueOf(p.getObjectId())))
			{
				org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().setBotHot(p.getName(), hot, msg -> LOGGER.warning("BotAi hunt-pin: " + msg));
			}
		}
	}

	static long botIdOf(Player p)
	{
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			if (e.getValue() == p)
			{
				return e.getKey();
			}
		}
		return 0;
	}

	private static String leaderPersona(org.l2jmobius.gameserver.model.clan.Clan clan, Map<String, Player> byName)
	{
		final Player leader = byName.get(clan.getLeaderName());
		if ((leader == null) || (_profiles == null))
		{
			return com.livingworlds.botai.social.ClanBrief.persona(clan.getLeaderName(), "лидер", 40, 0.5, 0.5, 0.5);
		}
		final com.livingworlds.botai.persistence.BotProfile pr = _profiles.profileOf((int) leaderBotIdOf(leader), leader.getName());
		return com.livingworlds.botai.social.ClanBrief.persona(leader.getName(), leader.getClass().getSimpleName(), leader.getLevel(), pr.aggression(), pr.discipline(), pr.ambition());
	}

	private static long leaderBotIdOf(Player leader)
	{
		for (Map.Entry<Long, Player> e : hotBots().entrySet())
		{
			if (e.getValue() == leader)
			{
				return e.getKey();
			}
		}
		return 0;
	}

	/** Wi 3.4 executor: an APPLIED council decision becomes engine state. */
	private static void executeCouncil(org.l2jmobius.gameserver.model.clan.Clan self, org.l2jmobius.gameserver.model.clan.Clan enemy, com.livingworlds.botai.mind.CouncilDecision d)
	{
		try
		{
			if ((d == null) || (self == null) || (enemy == null))
			{
				return; // vetoed or targets vanished
			}
			switch (d.action())
			{
				case "war_declare":
					org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().storeClanWars(self.getId(), enemy.getId());
					announceWar(self, enemy, "объявляет войну", d.rationale());
					_events.publish(new com.livingworlds.botai.events.BotEvent(BotEventType.CLAN_WAR_STARTED, self.getId(), enemy.getId(), 0));
					break;
				case "peace_offer":
					org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().deleteClanWars(self.getId(), enemy.getId());
					announceWar(self, enemy, "предлагает мир", d.rationale());
					_events.publish(new com.livingworlds.botai.events.BotEvent(BotEventType.CLAN_WAR_ENDED, self.getId(), enemy.getId(), 0));
					break;
				default:
					// revenge_focus / recruit / budget / hold: recorded in the
					// audit; semantics flow through the existing layers.
					break;
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi council executor failed: " + t);
		}
	}

	/** DoD §Phase3: announcement = template + the LLM's own phrase. */
	private static void announceWar(org.l2jmobius.gameserver.model.clan.Clan self, org.l2jmobius.gameserver.model.clan.Clan enemy, String verb, String rationale)
	{
		final String phrase = (rationale == null || rationale.isBlank()) ? "" : (" Причина: " + rationale + ".");
		final String line = "Клан " + self.getName() + " " + verb + " клану " + enemy.getName() + "." + phrase;
		LOGGER.info("BotAi council: " + line);
		for (Player p : hotBots().values())
		{
			final int cid = p.getClanId();
			if ((cid == self.getId()) || (cid == enemy.getId()))
			{
				p.sendMessage("[Совет клана] " + line);
			}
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

	static Map<Long, Player> hotBots()
	{
		return PhantomManager.getInstance().livingPopulationPhantoms();
	}

	/** One INFO line for the whole server: proves the L1 scan ran (Wi 1.3 AC3) without per-tick spam. */
	static final java.util.concurrent.atomic.AtomicBoolean L1_LOGGED = new java.util.concurrent.atomic.AtomicBoolean();
	static final java.util.Set<Integer> ARCHER_CLASS_IDS = java.util.Set.of(8, 23, 35); // Hawkeye, Silver Ranger, Phantom Ranger
	static final java.util.Set<Integer> HEALER_CLASS_IDS = java.util.Set.of(15, 16, 17, 29, 30, 43, 44); // Cleric line, Shillien Oracle line, Oracle line
	static final int[] HP_POTION_IDS =
	{
		1539, 1061, 1060
	}; // Greater Healing, Healing, Lesser Healing
	static final int[] MP_POTION_IDS =
	{
		728, 726
	}; // Mana Potion, Lesser
}
