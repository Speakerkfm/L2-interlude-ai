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
	/** Wi 2.7: anchor presence; in-memory, event-fed, never read by targeting. */
	private static com.livingworlds.botai.director.PresenceRegistry _presence;
	private static com.livingworlds.botai.social.SpotClaims _claims;
	private static com.livingworlds.botai.persistence.WarEventDao _warEvents;
	/** Wi 4.2/4.3 (§9.2): unified hunts (raid bosses + epics). M5: member
	 * objectIds snapshotted at assign — the engine reshuffles organic parties
	 * wholesale, and the hunt migrates to whichever live party kept the core. */
	private record Hunt(int bossId, String anchorKey, String name, int level, int x, int y, int z, boolean epic, java.util.Set<Long> members, long assignedAt)
	{
	}
	private static final java.util.Map<Long, Hunt> _hunts = new java.util.concurrent.ConcurrentHashMap<>();
	/** M33: recruit objectId -> consecutive silent joinParty failures. */
	private static final java.util.Map<Long, Integer> _rejoinFailCount = new java.util.concurrent.ConcurrentHashMap<>();
	/** M33: recruit objectId -> retry-after ms (3 silent failures = 5min backoff). */
	private static final java.util.Map<Long, Long> _rejoinFailUntil = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.Map<Long, Long> _rbLastEnd = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.Map<String, Long> _rbBenched = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.Set<Long> _rbEngaged = java.util.Collections.newSetFromMap(new java.util.concurrent.ConcurrentHashMap<>());
	private static final java.util.Set<Integer> _epicIds = java.util.concurrent.ConcurrentHashMap.newKeySet();
	private static final java.util.Map<Long, Long> _pkPatrols = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.Map<Long, Long> _pkPatrolEnd = new java.util.concurrent.ConcurrentHashMap<>();
	/** Wi 4.5 (§12.5): the single live mass battle (officer rally). */
	private static final class MassState
	{
		final long pairKey;
		final int clanA;
		final int clanB;
		final String rally;
		final int rx;
		final int ry;
		final int rz;
		final long callMs;
		boolean active;
		long startMs;
		int deathsA;
		int deathsB;
		final java.util.Set<Long> assembledA = java.util.concurrent.ConcurrentHashMap.newKeySet();
		final java.util.Set<Long> assembledB = java.util.concurrent.ConcurrentHashMap.newKeySet();
		MassState(long pairKey, int clanA, int clanB, String rally, int rx, int ry, int rz, long callMs)
		{
			this.pairKey = pairKey;
			this.clanA = clanA;
			this.clanB = clanB;
			this.rally = rally;
			this.rx = rx;
			this.ry = ry;
			this.rz = rz;
			this.callMs = callMs;
		}
	}
	private static com.livingworlds.botai.social.MercService _mercs;
	private static com.livingworlds.botai.director.ActivityWindows _windows;
	private static volatile MassState _mass;
	private static final java.util.Map<Long, Long> _massLastEnd = new java.util.concurrent.ConcurrentHashMap<>();
	private static java.util.List<Integer> _standClanIds = java.util.List.of();
	/** Wi 2.6: zone anchors from data/botai/zone-anchors.json (empty without the file). */
	private static final java.util.List<com.livingworlds.botai.mind.Anchor> _anchors = new java.util.ArrayList<>();
	/** M29: every anchor incl. approach-only waypoints — routing and nearest
	 * resolution need them, the farm pool must not offer them. */
	private static final java.util.List<com.livingworlds.botai.mind.Anchor> _allAnchors = new java.util.ArrayList<>();
	/** M29: deep lair waypoints are epic-approach aids, not farm spots — the
	 * repick ladder GK'd farmers INTO the Queen Ant lair (Draethdil 81k jump,
	 * dist=0 on her cell, then eaten). */
	private static final java.util.Set<String> NON_FARM_ANCHORS = java.util.Set.of("ant-nest-4");
 
	private static com.livingworlds.botai.director.GeoLearned _geoLearned;
	private static com.livingworlds.botai.director.GeoRouter _geoRouter;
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
	private static final java.util.Map<Long, long[]> _murderEpisode = new java.util.concurrent.ConcurrentHashMap<>();
	// ---- M39: feature observability — the structured gauges l2admin renders ----
	/** Current FSM-state histogram over live adapters (released on detach). */
	private static final java.util.Map<CombatState, java.util.concurrent.atomic.AtomicInteger> _fsmStates = new java.util.concurrent.ConcurrentHashMap<>();
	/** Current goal histogram over live adapters. */
	private static final java.util.Map<com.livingworlds.botai.mind.Goal, java.util.concurrent.atomic.AtomicInteger> _goalNow = new java.util.concurrent.ConcurrentHashMap<>();
	/** Cumulative hostility reasons of PICKED targets (what actually drives PvP). */
	private static final java.util.Map<HostilityReason, java.util.concurrent.atomic.AtomicLong> _hostPicked = new java.util.concurrent.ConcurrentHashMap<>();
	/** FSM oscillation counter: a transition straight back to the pre-previous state. */
	private static final java.util.concurrent.atomic.AtomicLong _oscCount = new java.util.concurrent.atomic.AtomicLong();
	/** Retreat entries by trigger source (first-true of hp/leader/outnumbered). */
	private static final java.util.concurrent.atomic.AtomicLong _retreatHp = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _retreatLeader = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _retreatOutnumbered = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _chainCaps = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _ambushRolls = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _ambushFired = new java.util.concurrent.atomic.AtomicLong();
	/** Hunt funnel (cumulative since boot) + assign→engage march accumulator. */
	private static final java.util.concurrent.atomic.AtomicLong _hfAssigned = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfEngaged = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfKilled = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfClosed = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfWiped = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfExpiredIdle = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfExpiredStale = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfDropped = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfMigrated = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfMarchMs = new java.util.concurrent.atomic.AtomicLong();
	private static final java.util.concurrent.atomic.AtomicLong _hfMarchN = new java.util.concurrent.atomic.AtomicLong();

	private static void gaugeInc(java.util.Map<?, java.util.concurrent.atomic.AtomicInteger> map, Object key)
	{
		@SuppressWarnings("unchecked")
		final java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger> m = (java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger>) map;
		m.computeIfAbsent(key, k -> new java.util.concurrent.atomic.AtomicInteger()).incrementAndGet();
	}

	private static void gaugeDec(java.util.Map<?, java.util.concurrent.atomic.AtomicInteger> map, Object key)
	{
		@SuppressWarnings("unchecked")
		final java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger> m = (java.util.Map<Object, java.util.concurrent.atomic.AtomicInteger>) map;
		final java.util.concurrent.atomic.AtomicInteger n = m.get(key);
		if (n != null)
		{
			n.decrementAndGet();
		}
	}

	private static void counterInc(java.util.Map<?, java.util.concurrent.atomic.AtomicLong> map, Object key)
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
	private static L0CombatFsm _l0;
	private static FocusBus _focusBus;
	private static com.livingworlds.botai.events.BotEventBus _events;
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
			// 48h-soak lesson: one OOME anywhere below suppressed this task
			// forever (scheduleWithFixedDelay semantics — Error escapes) and
			// the whole periodic layer (events line, director, wars, healer
			// stats) died at hour 3.7 while shards kept running. Skip the
			// cycle, log, survive.
			try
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
			// M39: structured feature gauges — parsed by gen-dashboard into the
			// l2admin "BotAi features" page. Gauges = current, counters = since boot.
			final StringBuilder hunts = new StringBuilder("BotAi hunts: active=" + _hunts.size() + "/" + BotAiConfig.RB_HUNT_MAX_CONCURRENT);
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
			catch (Throwable th)
			{
				LOGGER.warning("BotAi periodic: cycle skipped: " + th);
			}
		}, 60, 60, TimeUnit.SECONDS);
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
	private static void journalSkillUse(long botId, org.l2jmobius.gameserver.model.actor.Player caster, org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureSkillUse event)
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
				_combatJournal.write(js.toString());
				_combatJournal.newLine();
				_combatJournal.flush();
				if (_combatJournalFile.length() > BotAiConfig.EVENT_LOG_MAX_BYTES)
				{
					final java.io.File rotated = new java.io.File(_combatJournalFile.getParentFile(), "BotAi-combat.jsonl.1");
					rotated.delete();
					_combatJournal.close();
					_combatJournalFile.renameTo(rotated);
					_combatJournal = new java.io.BufferedWriter(new java.io.FileWriter(_combatJournalFile, true));
				}
			}
		}
		catch (Throwable ignored)
		{
			// never let the journal kill a game-thread cast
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
	private static String partyLeaderOf(long partyKey)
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
			for (Map.Entry<Long, Player> e : hotBots().entrySet())
			{
				final Player p = e.getValue();
				if ((p == null) || !p.isOnline() || p.isDead())
				{
					continue;
				}
				final long pk = LivingBotAdapter.partyKeyOf(p, e.getKey());
				refs.putIfAbsent(pk, new com.livingworlds.botai.director.RbPlan.PartyRef(pk, p.getLevel(), p.getX(), p.getY(), p.getZ(), true, p.getParty() != null ? p.getParty().getMemberCount() : 1));
				if (p.getParty() != null)
				{
					final java.util.Set<Long> ids = liveMembers.computeIfAbsent(Long.valueOf(pk), k -> new java.util.HashSet<>());
					for (Player m : p.getParty().getMembers())
					{
						ids.add(Long.valueOf(m.getObjectId()));
					}
				}
			}
			// finish/wipe pass; M5 migrations apply after the loop (no CME)
			final java.util.List<Object[]> huntMigrations = new java.util.ArrayList<>();
			for (var it = _hunts.entrySet().iterator(); it.hasNext();)
			{
				final var a = it.next();
				final Hunt hunt = a.getValue();
				// Wi 5.7 monitoring: first contact with the boss = engage.
				if (_warEvents != null)
				{
					final Long pk = a.getKey();
					if (!_rbEngaged.contains(pk))
					{
						for (Map.Entry<Long, Player> he : hotBots().entrySet())
						{
							final Player hp = he.getValue();
							if ((hp == null) || (hp.getTarget() == null))
							{
								continue;
							}
							final int tb = hp.getTarget().getId();
							if ((tb == hunt.bossId()) && (LivingBotAdapter.partyKeyOf(hp, he.getKey()) == pk))
							{
							_rbEngaged.add(pk);
							_hfEngaged.incrementAndGet(); // M39
							if (hunt.assignedAt() > 0)
							{
								_hfMarchMs.addAndGet(System.currentTimeMillis() - hunt.assignedAt());
								_hfMarchN.incrementAndGet();
							}
							final String engLeader = partyLeaderOf(pk);
								_warEvents.record(hunt.epic() ? "EPIC" : "RAID_BOSS", null, null, null, null, 2, hunt.name(), (hunt.epic() ? "epic-engage" : "rb-engage") + (engLeader == null ? "" : " by " + engLeader));
								LOGGER.info("BotAi " + (hunt.epic() ? "epic-engage" : "rb-engage") + ": party=" + pk + " fights " + hunt.name());
								break;
							}
						}
					}
				}
				// M13: keep the hunting party alive — the engine's errand
				// planner pulls members out one by one and the quorum dies at
				// the boss's door. Re-join online snapshot members who are not
				// held by another party (max 2 per pass, no stampede).
				if (!hunt.members().isEmpty())
				{
					Party carry = null;
					for (Map.Entry<Long, Player> ce : hotBots().entrySet())
					{
						final Player cp = ce.getValue();
						if ((cp != null) && (LivingBotAdapter.partyKeyOf(cp, ce.getKey()) == a.getKey()) && (cp.getParty() != null))
						{
							carry = cp.getParty();
							break;
						}
					}
					if (carry != null)
					{
						final java.util.Set<Long> current = new java.util.HashSet<>();
						for (Player m : carry.getMembers())
						{
							current.add(Long.valueOf(m.getObjectId()));
						}
						if (current.size() < hunt.members().size())
						{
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
								// M33: a recruit that silently failed to join three
								// times is left alone for a while.
								final Long failUntil = _rejoinFailUntil.get(rid);
								if ((failUntil != null) && (now < failUntil.longValue()))
								{
									continue;
								}
								for (Map.Entry<Long, Player> re : hotBots().entrySet())
								{
									final Player rp = re.getValue();
									if ((rp != null) && (rp.getObjectId() == rid.longValue()) && (rp.getParty() == null))
									{
										rp.joinParty(carry);
										if (rp.getParty() == carry)
										{
											_rejoinFailCount.remove(rid);
											LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " re-joins " + rp.getName() + " for " + hunt.anchorKey());
										}
										else
										{
											// M33: joinParty is void — verify the outcome.
											// The unconditional log claimed 57 re-joins for
											// party 268474819 while nothing ever changed.
											final int fails = _rejoinFailCount.merge(rid, Integer.valueOf(1), Integer::sum);
											if (fails >= 3)
											{
												_rejoinFailCount.remove(rid);
												_rejoinFailUntil.put(rid, Long.valueOf(now + 300_000L));
												LOGGER.warning("BotAi rb-hunt: party=" + a.getKey() + " recruit " + rp.getName() + " failed to re-join x3 for " + hunt.anchorKey() + " — backing off 5min");
											}
										}
										break;
									}
								}
							}
						}
					}
				}
				// F2 (Coreus episode, 2026-12-18): a dissolved party drops its
				// hunt quietly; a boss slain by others closes it WITHOUT credit.
				final boolean bossDead = hunt.epic() ? !epicAliveCheck(hunt) : !rbAliveCheck(hunt);
				final boolean seen = partySeen(a.getKey());
				com.livingworlds.botai.director.RbPlan.HuntEnd end = com.livingworlds.botai.director.RbPlan.finish(seen, bossDead, seen && partyAllDead(a.getKey()), _rbEngaged.contains(a.getKey()));
				// M37: expiry only when no event won — a 61-minute kill still
				// gets its credit.
				if (end == com.livingworlds.botai.director.RbPlan.HuntEnd.KEEP)
				{
					end = com.livingworlds.botai.director.RbPlan.deadlineEnd(_rbEngaged.contains(a.getKey()), now - hunt.assignedAt());
				}
				switch (end)
				{
					case DROP_ORPHAN:
						// M5: the engine reshuffles organic parties wholesale —
						// hand the hunt to the live party that kept the core
						// instead of killing a 10-minute march with a 2-minute
						// party key.
						final Long mig = com.livingworlds.botai.director.RbPlan.migrateHuntTarget(a.getKey(), hunt.members(), com.livingworlds.botai.config.BotAiConfig.RB_HUNT_MIN_MEMBERS, liveMembers, _hunts.keySet());
						if (mig != null)
						{
							huntMigrations.add(new Object[] { mig, hunt });
							_rbEngaged.remove(a.getKey());
							_hfMigrated.incrementAndGet(); // M39
							LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " dissolved, hunt migrated to party=" + mig + " (" + hunt.anchorKey() + ")");
						}
						else
						{
							_hfDropped.incrementAndGet(); // M39
							it.remove();
							_rbEngaged.remove(a.getKey());
							// M19: hunt over — members may go engine-cold again.
							pinHuntMembers(hunt.members(), false);
							LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " dissolved, hunt dropped (" + hunt.anchorKey() + ")");
						}
						break;
					case CLOSE_NO_CREDIT:
						it.remove();
						_hfClosed.incrementAndGet(); // M39
						_rbEngaged.remove(a.getKey());
						// M19: hunt over — members may go engine-cold again.
						pinHuntMembers(hunt.members(), false);
						LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " closed, boss slain elsewhere (" + hunt.anchorKey() + ")");
						break;
					case CREDIT_KILL:
						_hfKilled.incrementAndGet(); // M39
						if (_warEvents != null)
						{
							final String killLeader = partyLeaderOf(a.getKey());
							_warEvents.record(hunt.epic() ? "EPIC" : "RAID_BOSS", null, null, null, null, 3, hunt.name(), (hunt.epic() ? "epic-kill" : "rb-kill") + (killLeader == null ? "" : " by " + killLeader));
						}
						LOGGER.info("BotAi " + (hunt.epic() ? "epic-kill" : "rb-kill") + ": party=" + a.getKey() + " slew " + hunt.name() + " (" + hunt.anchorKey() + ")");
						_rbLastEnd.put(a.getKey(), now);
						it.remove();
						_rbEngaged.remove(a.getKey());
						// M19: hunt over — members may go engine-cold again.
						pinHuntMembers(hunt.members(), false);
						break;
					case WIPE_BENCH:
						_hfWiped.incrementAndGet(); // M39
						if (_warEvents != null)
						{
							final String wipeLeader = partyLeaderOf(a.getKey());
							_warEvents.record(hunt.epic() ? "EPIC" : "RAID_BOSS", null, null, null, null, 2, hunt.name(), (hunt.epic() ? "epic-wipe" : "rb-wipe") + (wipeLeader == null ? "" : " by " + wipeLeader));
						}
						_rbBenched.put(hunt.anchorKey(), now + 3_600_000L);
						_rbLastEnd.put(a.getKey(), now);
						it.remove();
						_rbEngaged.remove(a.getKey());
						// M19: hunt over — members may go engine-cold again.
						pinHuntMembers(hunt.members(), false);
						LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " wiped on " + hunt.anchorKey() + ", benched 1h");
						break;
					case EXPIRE_IDLE:
						_hfExpiredIdle.incrementAndGet(); // M39
						if (_warEvents != null)
						{
							_warEvents.record(hunt.epic() ? "EPIC" : "RAID_BOSS", null, null, null, null, 2, hunt.name(), (hunt.epic() ? "epic-expire" : "rb-expire") + " idle");
						}
						it.remove();
						_rbEngaged.remove(a.getKey());
						_rbLastEnd.put(a.getKey(), now);
						_rbBenched.put(hunt.anchorKey(), now + 600_000L);
						// M19: hunt over — members may go engine-cold again.
						pinHuntMembers(hunt.members(), false);
						LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " never reached " + hunt.anchorKey() + " within " + BotAiConfig.RB_HUNT_ENGAGE_DEADLINE_MIN + "min — hunt expired, boss benched 10min");
						break;
					case EXPIRE_STALE:
						_hfExpiredStale.incrementAndGet(); // M39
						if (_warEvents != null)
						{
							_warEvents.record(hunt.epic() ? "EPIC" : "RAID_BOSS", null, null, null, null, 2, hunt.name(), (hunt.epic() ? "epic-expire" : "rb-expire") + " stale");
						}
						it.remove();
						_rbEngaged.remove(a.getKey());
						_rbLastEnd.put(a.getKey(), now);
						_rbBenched.put(hunt.anchorKey(), now + 3_600_000L);
						pinHuntMembers(hunt.members(), false);
						LOGGER.info("BotAi rb-hunt: party=" + a.getKey() + " fight on " + hunt.anchorKey() + " ran past " + BotAiConfig.RB_HUNT_TOTAL_CAP_MIN + "min — hunt expired, boss benched 1h");
						break;
					default:
						break;
				}
			}
			// assignment pass: lower-band RB spawns
			final java.util.List<Object[]> aliveTargets = new java.util.ArrayList<>();
			// Hunt coordinates go stale the moment a boss moves — refresh from
			// the live npc every tick so chunked travel walks at the boss, not
			// at its assignment-time position (evidence: distance to Queen Ant
			// grew +2k/min while the bot was walking).
			for (var hEntry : _hunts.entrySet())
			{
				final Hunt h = hEntry.getValue();
				if (h.epic())
				{
					for (org.l2jmobius.gameserver.model.WorldObject wo : World.getInstance().getVisibleObjects())
					{
						if ((wo instanceof org.l2jmobius.gameserver.model.actor.instance.GrandBoss gb) && (gb.getId() == h.bossId()) && !gb.isDead())
						{
							hEntry.setValue(new Hunt(h.bossId(), h.anchorKey(), gb.getName(), h.level(), gb.getX(), gb.getY(), gb.getZ(), true, h.members(), h.assignedAt()));
							break;
						}
					}
				}
				else
				{
					final var sp = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns().get(h.bossId());
					final var n = (sp != null) ? sp.getLastSpawn() : null;
					if ((n != null) && !n.isDead())
					{
						hEntry.setValue(new Hunt(h.bossId(), h.anchorKey(), n.getName(), h.level(), n.getX(), n.getY(), n.getZ(), false, h.members(), h.assignedAt()));
					}
				}
			}
			// M5: apply hunt migrations collected by the finish pass.
			for (Object[] mv : huntMigrations)
			{
				_hunts.put((Long) mv[0], (Hunt) mv[1]);
				// M19: the new carrier's members are pinned too.
				pinHuntMembers(((Hunt) mv[1]).members(), true);
			}
			// assignment pass: grand bosses from the world (Wi 4.3)
			if (BotAiConfig.EPIC_HUNT_ENABLED)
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
						_epicIds.add(gb.getId());
						if (!gb.isDead())
						{
							aliveTargets.add(new Object[]
							{
								gb.getId(), "epic-" + gb.getId(), gb.getName(), Integer.valueOf(gb.getLevel()), Integer.valueOf(gb.getX()), Integer.valueOf(gb.getY()), Integer.valueOf(gb.getZ()), Boolean.TRUE
							});
						}
					}
				}
			}
			if (BotAiConfig.RB_HUNT_ENABLED)
			{
				final var spawns = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns();
				for (Map.Entry<Integer, org.l2jmobius.gameserver.model.spawns.Spawn> e : spawns.entrySet())
				{
					final int bossId = e.getKey();
					final var npc = e.getValue().getLastSpawn();
					if ((npc == null) || npc.isDead())
					{
						continue;
					}
					final int level = e.getValue().getTemplate().getLevel();
					if ((level < 20) || (level > 76))
					{
						continue;
					}
					aliveTargets.add(new Object[]
					{
						bossId, "rb-" + bossId, npc.getName(), Integer.valueOf(level), Integer.valueOf(npc.getX()), Integer.valueOf(npc.getY()), Integer.valueOf(npc.getZ()), Boolean.FALSE
					});
				}
			}
			int concurrent = _hunts.size();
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
				if (!com.livingworlds.botai.director.RbPlan.benched(key, now, _rbBenched))
				{
					continue;
				}
				// M36: a boss camped in a foreign zerg grinds hunt parties down
				// before the DPS race is won — park it for this window.
				final java.util.Set<Long> foreign = new java.util.HashSet<>();
				for (Map.Entry<Long, Player> fe : hotBots().entrySet())
				{
					final Player fp = fe.getValue();
					if ((fp == null) || !fp.isOnline() || fp.isDead())
					{
						continue;
					}
					final long dx = fp.getX() - ((Integer) t[4]).intValue();
					final long dy = fp.getY() - ((Integer) t[5]).intValue();
					if ((dx * dx + dy * dy) < 16_000_000L) // 4000 units
					{
						final long fpk = LivingBotAdapter.partyKeyOf(fp, fe.getKey());
						if ((fpk != 0) && !_hunts.containsKey(fpk))
						{
							foreign.add(Long.valueOf(fpk));
						}
					}
				}
				if (com.livingworlds.botai.director.RbPlan.zergBlocked(foreign.size(), BotAiConfig.RB_ZERG_PARTIES))
				{
					continue;
				}
				final int cap = epic ? BotAiConfig.EPIC_MAX_PARTIES : BotAiConfig.RB_HUNT_MAX_PARTIES;
				final int radius = epic ? BotAiConfig.EPIC_HUNT_RADIUS : BotAiConfig.RB_HUNT_RADIUS;
				long assignedHere = _hunts.values().stream().filter(h -> h.bossId() == bossId).count();
				if (assignedHere >= cap)
				{
					continue;
				}
				final com.livingworlds.botai.director.RbPlan.RbTarget target = new com.livingworlds.botai.director.RbPlan.RbTarget(bossId, name, level, (Integer) t[4], (Integer) t[5], (Integer) t[6]);
				final java.util.List<com.livingworlds.botai.director.RbPlan.PartyRef> free = new java.util.ArrayList<>();
				for (Map.Entry<Long, com.livingworlds.botai.director.RbPlan.PartyRef> r : refs.entrySet())
				{
					if (_hunts.containsKey(r.getKey()) || !com.livingworlds.botai.director.RbPlan.cooldownOk(r.getKey(), now, _rbLastEnd))
					{
						continue;
					}
					free.add(r.getValue());
				}
				final var picked = com.livingworlds.botai.director.RbPlan.pickParties(target, free, cap - (int) assignedHere, radius, 7, _claims.holderParties(now));
				for (Long pk : picked)
				{
					// M5: snapshot the member ids — parties reshuffle, the hunt
					// must survive by identity, not by key.
					final java.util.Set<Long> snapshot = liveMembers.get(pk);
					_hunts.put(pk, new Hunt(bossId, key, name, level, target.x(), target.y(), target.z(), epic, snapshot == null ? java.util.Set.of() : java.util.Set.copyOf(snapshot), now));
					_hfAssigned.incrementAndGet(); // M39
					// M19: marchers stay engine-hot for the whole hunt.
					pinHuntMembers(snapshot, true);
					concurrent++;
					assignedHere++;
					if (_warEvents != null)
					{
						// Wi 5.7 monitoring: full boss lifecycle in war_event
						// (assign -> engage -> kill/wipe), not just the kill.
						// spot = boss NAME (anchor keys like rb-25092 read as ids
						// on the dashboard); note carries the party leader.
						final Integer size = partySizeOf(pk);
						final String leader = partyLeaderOf(pk);
						_warEvents.record(epic ? "EPIC" : "RAID_BOSS", null, null, null, null, size == null ? 2 : size, name, (epic ? "epic-assign" : "rb-assign") + (leader == null ? "" : " by " + leader));
					}
					LOGGER.info("BotAi rb-hunt: party=" + pk + " assigned " + key + " (" + name + ", lv" + level + ")" + (assignedHere == 1 ? " single" : " contested"));
				}
			}
		}
		catch (Throwable t)
		{
			// A throwing periodic task is cancelled silently by the executor.
			LOGGER.warning("BotAi rb hunt tick failed: " + t);
		}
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

	private static String nearestAnchorName(int x, int y)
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

	private static com.livingworlds.botai.mind.Anchor anchorByName(String name)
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

	private static int standClanOf(long botId)
	{
		if (_standClanIds.isEmpty())
		{
			return 0;
		}
		return _standClanIds.get((int) Math.floorMod(botId, _standClanIds.size()));
	}

	/** Wi 4.5 (§12.5): officer rally tick — call, assemble, start, outcome. */
	/** Wi 4.10: when the anchor reached the bench (for retry-TTL). */
	private static final java.util.concurrent.ConcurrentHashMap<String, Long> ANCHOR_BENCH_AT = new java.util.concurrent.ConcurrentHashMap<>();
	/** Wi 4.10: async geo healer core + fix queue + adapter registry. */
	private static com.livingworlds.botai.director.GeoHealer _geoHealer;

	/** 48h-soak fix: a demoted bot is benched from keep-warm for a while —
	 * re-heating it in the same minute recreated the churn war (25 heat/min
	 * vs 25 demote/min) that parked ~800 phantoms in engine memory. */
	private static final java.util.concurrent.ConcurrentHashMap<Integer, Long> _botDemoteAt = new java.util.concurrent.ConcurrentHashMap<>();
	private static final java.util.concurrent.ConcurrentLinkedQueue<long[]> _geoFixQueue = new java.util.concurrent.ConcurrentLinkedQueue<>();
	private static final java.util.concurrent.ConcurrentHashMap<Integer, LivingBotAdapter> _geoAdapters = new java.util.concurrent.ConcurrentHashMap<>();
	private static long _geoSeen;
	private static long _geoFixed;

	private static void massBattleTick()
	{
		if (!BotAiConfig.MASS_BATTLE_ENABLED)
		{
			return;
		}
		// Wi 4.8 §9.5: массовые события наблюдаемы — только в прайм.
		if (BotAiConfig.ACTIVITY_WINDOWS_ENABLED && (_windows != null))
		{
			final int hour = java.time.LocalTime.now().getHour();
			if (!_windows.massAllowed(hour))
			{
				if (_mass == null)
				{
					LOGGER.info("BotAi windows: mass events blocked (hour=" + hour + ", " + (_windows.classify(hour) == com.livingworlds.botai.director.ActivityWindows.NIGHT ? "night" : "day") + ")");
				}
				return;
			}
		}
		try
		{
			final long now = System.currentTimeMillis();
			final MassState ms = _mass;
			if (ms == null)
			{
				massCallPass(now);
				return;
			}
			if (!ms.active)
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
				return;
			}
			if (now > ms.startMs + BotAiConfig.MASS_BATTLE_WINDOW_MIN * 60_000L)
			{
				final int w = com.livingworlds.botai.director.MassPlan.winner(ms.deathsA, ms.deathsB);
				if (_warEvents != null)
				{
					_warEvents.record("MASS_BATTLE", null, ms.clanA, ms.clanB, w == 1 ? ms.clanA : (w == 2 ? ms.clanB : null), ms.assembledA.size() + ms.assembledB.size(), ms.rally, "losses " + ms.deathsA + ":" + ms.deathsB);
				}
				LOGGER.info("BotAi mass: battle OVER " + ms.clanA + " vs " + ms.clanB + " at " + ms.rally + ", losses " + ms.deathsA + ":" + ms.deathsB + ", winner=" + (w == 0 ? "none" : w));
				if (_mercs != null)
				{
					final var c = _mercs.newest(System.currentTimeMillis());
					if ((c != null) && (c.clanId == ms.clanA))
					{
						final java.util.List<Long> mercenaries = _mercs.joinedPlayers(c);
						final long paid = _mercs.settle(c);
						if (paid > 0)
						{
							// §8.5: the payout is real adena from the war chest.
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
					}
				}
				_massLastEnd.put(ms.pairKey, now);
				_mass = null;
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi mass tick failed: " + t);
			t.printStackTrace();
		}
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
		// an ACTIVE engine war between two populated clans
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
				if (!com.livingworlds.botai.director.MassPlan.shouldCall(true, partiesPerClan.getOrDefault(a, 0), partiesPerClan.getOrDefault(b, 0), now, _massLastEnd, a, b))
				{
					continue;
				}
				// front: per-anchor clan party counts from the registry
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
				_mass = new MassState(com.livingworlds.botai.director.MassPlan.pairKey(a, b), a, b, rallyKey, use.x(), use.y(), use.z(), now);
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
				return;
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

	/**
	 * Wi 2.9b stand keep-warm: revived-in-town bots cool to rows and the
	 * one-shot measure list never re-hots them — the roster bled 462→387 over
	 * 80 min. Re-hot cooled healthy rows so the population stays materialized.
	 * Dev stand only (ini-gated, default off).
	 */
	/** Wi 4.10: async pass — poll the healer core for stuck bots, queue fixes. */
	private static final class GeoHealerPass implements Runnable
	{
		static final GeoHealerPass INSTANCE = new GeoHealerPass();

		@Override
		public void run()
		{
			try
			{
				if (_geoHealer == null)
				{
					return;
				}
				final long now = System.currentTimeMillis();
				for (Integer id : _geoAdapters.keySet())
				{
					final com.livingworlds.botai.director.GeoAction a = _geoHealer.pollAction(id, now);
					if (a != com.livingworlds.botai.director.GeoAction.NOOP)
					{
						_geoFixQueue.add(new long[]
						{
							id.longValue(), a.ordinal()
						});
						_geoSeen++;
					}
				}
			}
			catch (Throwable t)
			{
				LOGGER.warning("BotAi geo: healer pass failed: " + t);
			}
		}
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

	private static final class HotFacts
	{
		final com.livingworlds.botai.director.HotTriggers.Facts f = new com.livingworlds.botai.director.HotTriggers.Facts();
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
	private static void economyOnKill(Player killer, Player victim)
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
	private static void recordKillForKpi(String anchor)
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
			// M38: clan power vector from the REAL clans (the stand map saw one
			// flat clan on this world — gini 0.00 with 27 living clans, the
			// anti-snowball fully blind). Clanless bots carry no clan power.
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
			// Wi 5.3: adena in circulation (m0) = member wallets + clan chests
			long m0 = 0;
			for (Player hp : hotBots().values())
			{
				m0 += hp.getAdena();
			}
			if (BotAiConfig.EVENT_LOG_ENABLED)
			{
				try (java.sql.Connection c = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
					java.sql.Statement st = c.createStatement();
					java.sql.ResultSet rs = st.executeQuery("SELECT COALESCE(SUM(adena),0) FROM war_chest"))
				{
					while (rs.next())
					{
						m0 += rs.getLong(1);
					}
				}
				catch (Throwable ignored)
				{
				}
			}
			_econM0 = m0;
			// M38: the incident rate is the real kill count of the last hour
			// (pruned in passing; deque stays exact between cycles).
			final long nowMs = System.currentTimeMillis();
			while ((_pvpKillMs.peekFirst() != null) && (_pvpKillMs.peekFirst().longValue() <= nowMs - 3_600_000L))
			{
				_pvpKillMs.pollFirst();
			}
			final int incidents1h = pvpIncidentsPerHour(nowMs);
			final com.livingworlds.botai.director.WorldMetrics.Snapshot snap = new com.livingworlds.botai.director.WorldMetrics.Snapshot(com.livingworlds.botai.director.WorldMetrics.gini(power), power, incidents1h, incidents1h, pk, mass, wars, 0, hotBots().size() / 100.0);
			_lastIncidentsPerHour = incidents1h;
			LOGGER.info("BotAi director: gini=" + String.format("%.2f", snap.gini) + " clans=" + power.length + " inc/h=" + snap.incidentsPerHour + " mass24=" + snap.massBattles24h + " wars=" + snap.activeWars);
			appendDirectorJournal(snap);
			for (com.livingworlds.botai.director.WorldDirector.Action a : _director.decide(snap))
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
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi director tick failed: " + t);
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
			// hot botId -> engine data
			// Stand politics: membership is a deterministic botId->engine-clan
			// map (wearing the clan in-world corrupted the phantom lifecycle:
			// roster collapsed 474->13). Engine clans are real; the tag over
			// the head waits for the module's organic joins (Phase 5).
			final java.util.List<Integer> clanIds = new java.util.ArrayList<>();
			for (org.l2jmobius.gameserver.model.clan.Clan c : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClans())
			{
				clanIds.add(c.getId());
			}
			java.util.Collections.sort(clanIds);
			final Map<Integer, java.util.List<Player>> perClan = new java.util.HashMap<>();
			final Map<String, Player> byName = new java.util.HashMap<>();
			for (Map.Entry<Long, Player> en : hot.entrySet())
			{
				if (clanIds.isEmpty())
				{
					break;
				}
				final int clanId = clanIds.get((int) Math.floorMod(en.getKey(), clanIds.size()));
				perClan.computeIfAbsent(clanId, k -> new java.util.ArrayList<>()).add(en.getValue());
				byName.put(en.getValue().getName(), en.getValue());
			}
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
			// l2admin resolution: stand priming creates clans with fresh ids
			// each boot, so clan_data alone cannot name a council_decision row
			// written this run. Persist the live id->name map next to the
			// journals (same pattern as LivingPopulation.json).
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
			// grudges: DEATH semantics are victim=botId, killer=objectId —
			// pair every hot victim with every hot killer of the other clan.
			// Membership is the deterministic map key, NEVER Player.getClanId()
			// (bots carry no in-world clan since the setClan revert).
			for (Map.Entry<Integer, java.util.List<Player>> ea : perClan.entrySet())
			{
				for (Map.Entry<Integer, java.util.List<Player>> eb : perClan.entrySet())
				{
					if (ea.getKey().intValue() == eb.getKey().intValue())
					{
						continue;
					}
					int sum = 0;
					for (Player va : ea.getValue())
					{
						final int victimBotId = (int) botIdOf(va);
						for (Player kb : eb.getValue())
						{
							sum += _grudges == null ? 0 : _grudges.openSeverityFor(victimBotId, kb.getObjectId());
						}
					}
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
			// WAR_REVIEW per §7.2: grudge over threshold, no active war
			// 48h-soak: stagger the pass — a t=0 burst across every clan hit
			// the provider with parallel calls (one 429) and burned each
			// clan's cadence, silencing the council for the whole cooldown.
			final long senseSlot = (System.currentTimeMillis() / 60_000L) % 3;
			for (com.livingworlds.botai.social.ClanBrief.ClanFacts self : facts.values())
			{
				if ((self.clanId() % 3) != senseSlot)
				{
					continue;
				}
				for (Map.Entry<Integer, Integer> g : self.grudges().entrySet())
				{
					final int enemyId = g.getKey();
					if ((g.getValue() <= BotAiConfig.WAR_DECLARE_THRESHOLD) || self.warWith().contains(enemyId) || !facts.containsKey(enemyId))
					{
						continue;
					}
					final org.l2jmobius.gameserver.model.clan.Clan engine = engineClans.get(self.clanId());
					final java.util.List<Player> members = perClan.get(self.clanId());
					if ((engine == null) || (members == null))
					{
						continue;
					}
					LOGGER.info("BotAi council: WAR_REVIEW clan=" + engine.getName() + " members=" + members.size() + " grudge=" + g.getValue() + " vs " + engineClans.get(enemyId).getName());
					final String persona = leaderPersona(engine, byName);
					final var allFacts = new java.util.ArrayList<>(facts.values());
					_council.advise(self.clanId(), "WAR_REVIEW", self, allFacts, members.size(), engine.getLevel(), enemyId, persona)
						.thenAccept(d -> executeCouncil(engine, engineClans.get(enemyId), d));
					break; // one review per clan per pass
				}
			}
		}
		catch (Throwable t)
		{
			LOGGER.warning("BotAi clan sense failed: " + t);
		}
	}

	/** M19 (Lyrithrok lesson): the engine's phantom rotation cools hunt
	 * marchers mid-journey (a bot 2.5k from Core read hot=false in the
	 * dump) while the BotAi tick keeps driving a phantom the engine no
	 * longer simulates — the march silently stalls. Pin the snapshot
	 * members ENGINE-hot for the whole hunt; release at its end. */
	private static void pinHuntMembers(java.util.Set<Long> objectIds, boolean hot)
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

	private static long botIdOf(Player p)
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
		/** Wi 2.6: current §4.4 goal and the farm anchor picked for the level. */
		private com.livingworlds.botai.mind.Goal _goal = com.livingworlds.botai.mind.Goal.FARM_SPOT;
		/** M39: gauge bookkeeping for the FSM-state and goal histograms. */
		/** M40: rising-edge memory for the retreat-episode counter. */
		private boolean _retreatWas;
		private CombatState _stateGauge;
		private CombatState _statePrevPrev;
		private com.livingworlds.botai.mind.Goal _goalGauge;

		private void holdState(CombatState s)
		{
			if (_stateGauge != null)
			{
				gaugeDec(_fsmStates, _stateGauge);
			}
			_stateGauge = s;
			gaugeInc(_fsmStates, s);
		}

		private void releaseGauges()
		{
			if (_stateGauge != null)
			{
				gaugeDec(_fsmStates, _stateGauge);
				_stateGauge = null;
			}
			if (_goalGauge != null)
			{
				gaugeDec(_goalNow, _goalGauge);
				_goalGauge = null;
			}
		}

		private void retuneGoal(com.livingworlds.botai.mind.Goal g)
		{
			if (_goalGauge != null)
			{
				gaugeDec(_goalNow, _goalGauge);
			}
			_goalGauge = g;
			gaugeInc(_goalNow, g);
		}
		private boolean _goalPublished;
		private long _goalChangedMs;
		private long _travelLoggedMs;
		/** Wi 2.9: stuck detection while traveling. */
		private long _travelCheckMs;
		private int[] _lastTravelPos;
		private int _stuckStrikes;
		private long _lastMoveToMs;
		/** Wi 4.10: last GK-jump (anti-cycle cooldown). */
		private long _lastGkMs;
		/** D4: last hunt-branch skill cast on the raid boss. */
		private long _lastBossCastMs;
		/** Wi 5.6: travel leg origin — proves the edge on arrival (real ms). */
		private String _travelLegFrom;
		private long _travelLegStartMs;
		private boolean _travelLegGk;
		/** Rotating-killer anti-camp: death streak at one anchor (any killers). */
		private final com.livingworlds.botai.mind.VictimCamp _victimCamp = new com.livingworlds.botai.mind.VictimCamp(BotAiConfig.PVP_VICTIM_MIGRATE_DEATHS, BotAiConfig.PVP_VICTIM_CAMP_WINDOW_MIN);
		private boolean _wasDead;
		/** Solo zerg-evasion: last time >=2 distinct parties were in radius. */
		private long _soloPressureMs;
		private long _lastSoloPressureLogMs;
		/** Wi 5.6 s2: pending micro-escape awaiting its freed-confirmation. */
		private int[] _lastEscVec;
		private long _lastEscAt;
		private int _lastEscX;
		private int _lastEscY;
		/** D5 (Ashel ping-pong): personal anchor bans carry a 60s TTL — the old
		 * Set was cleared by the relaxation ladder after one pass, so a bot with
		 * two viable anchors flipped A<->B every 2s (104 fail-repicks / 3 min). */
		private final java.util.Map<String, Long> _badAnchorsUntil = new java.util.concurrent.ConcurrentHashMap<>();
		/** D5: fail-repick cooldown — a fresh repick gets its walk window. */
		private long _failRepickMs;
		/** M28: no new hostile acquisition right after a pursuit break-off —
		 * the FSM must fall back to IDLE/PATROL so the goal layer (farming)
		 * gets its turn instead of an endless chase chain (Ithor: 13 pursuits,
		 * zero farm goals in 9 minutes). */
		private long _pursuitCooldownUntilMs;
		/** M30: visibility flicker keeps refreshing _lastSeenAtMs so the
		 * per-sighting cap never trips (Quoran: 49 pursuits, 0 farm; 90
		 * pursue-lines in 15 min). The chain gets a hard total budget. */
		private long _pursuitChainTargetId;
		private long _pursuitChainStartMs;
		/** M30: three stuck-repicks within 10 minutes escalate to a direct
		 * arrival instead of feeding the ladder (Broilyr: 6 repicks / 15 min). */
		private long _stuckStormStartMs;
		private int _stuckStormCount;
		/** M35 (owner request): karma after a PK makes a murderer — the only
		 * goal is clearing the location of foreign players; nothing overrides
		 * it and only the murderer's own death ends it (karma -> 0). */
		private boolean _murderer;
		/** M41: rampage lapsed — the killer farms while red instead of chasing. */
		private boolean _murderLapsed;
		private long _murderAscendMs;
		private int _murderKills;
		/** M10: hunt-travel watchdog — check cadence, last pos, stall strikes, GK cooldown. */
		private long _huntTravelCheckMs;
		private int[] _lastHuntTravelPos;
		private int _huntStallStrikes;
		private long _lastHuntGkMs;
		/** M21: hunt cell the engine's full-leg MOVE_TO was last issued for. */
		private int[] _lastFullLeg;
		/** M22a: when the full-leg intention was last issued (throttle). */
		private long _lastFullLegMs;
		/** M25: best (smallest) distance-to-boss seen for the current hunt and
		 * when it was last improved — the orbit detector's memory. */
		private int _bestRbDist = Integer.MAX_VALUE;
		private long _bestRbDistMs;

		private boolean anchorBad(String anchor, long nowMs)
		{
			final Long until = _badAnchorsUntil.get(anchor);
			return (until != null) && (until > nowMs);
		}

		private void markAnchorBad(String anchor, long nowMs)
		{
			_badAnchorsUntil.put(anchor, nowMs + 60_000L);
		}
	/** Owner 2026-12-18: next allowed eviction from a globally benched anchor (cooldown). */
	private long _evictNextMs;
	/** Sticky farm target (owner 2026-12-18): held until dead/gone, logged only on change. */
	private volatile int _farmTargetId;
	private volatile java.lang.ref.WeakReference<org.l2jmobius.gameserver.model.actor.instance.Monster> _farmTarget;
	private volatile int _lastFarmLogId;
	/** Chronic withdrawer (owner 2026-12-18): demands every ~10 min dodge the
	 * 10-min global strike window forever; N personal withdrawals migrate the bot. */
	private String _withdrawAnchor;
	private int _withdrawCount;

		/** 48h-soak fix: the ambush roll is deterministic inside its minute
		 * window, so the §9.7 event used to republish on every 500 ms scoring
		 * pass — 1.08M publications and 60% of the event journal in 5 h.
		 * Latch per (other bot, window): publish once, stay hostile all window. */
		/** Wi 2.7: the anchor the party currently occupies (null = off-grid). */
		private String _presenceAnchor;
		private long _lastAnchorCheckMs;
		private volatile com.livingworlds.botai.mind.Anchor _anchor;
		private long _l1LastMs;
		private long _l1Tick;
		private volatile TargetFacts _bestTarget;
		private volatile long _intendedTargetId;
		private volatile boolean _focusAdopted;
		private volatile int _lastEnemyCount;
		private volatile int[] _lastHostilePos;
		private volatile SafePoint _safePoint;
		private long _attackHoldUntilMs;
		private long _attackedTargetId;
		private long _contestPartyKey;
		private long _contestUntilMs;
		private long _nextContestCheckMs;
		private long _pkPatrolUntilMs;
		private String _pkPatrolAnchor;
		private long _pkPatrolNextRollMs;
		/** P1: unresolved-fight watchdog — potion stalemates must disengage. */
		private long _fightStartMs;
		private final java.util.Map<Long, Long> _pairCooldownUntil = new java.util.concurrent.ConcurrentHashMap<>();
		private CombatState _lastState = CombatState.IDLE;
		private long _lastSeenAtMs;
		private int[] _lastSeenPos;
		private boolean _pursuing;
		private boolean _pursuitLogged;

		LivingBotAdapter(long livingBotId)
		{
			_id = livingBotId;
			if (BotAiConfig.GEO_HEALER_ENABLED)
			{
				_geoAdapters.put((int) livingBotId, this);
			}
			// Wi 2.1: load-or-seed the personality; DB hiccups degrade to
			// in-memory defaults, never to a dead bot.
			if (_profiles != null)
			{
				try
				{
					final Player p = hotBots().get(livingBotId);
					_profile = _profiles.profileOf((int) livingBotId, p == null ? null : p.getName());
				if (p != null)
				{
					// Wi 2.6: level-fitting anchor; presence-weighted
					// re-picking arrives with the Wi 2.7 registry.
					_anchor = com.livingworlds.botai.mind.SpotPicker.pick(_anchors, p.getLevel(), java.util.Map.of(), p.getX(), p.getY(), p.getZ());
					// Wi 2.9b: per-cast combat journal — the engine only fires
					// ON_CREATURE_SKILL_USE when the caster itself has a listener.
					if (BotAiConfig.COMBAT_JOURNAL)
					{
						p.addListener(new org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener(p, org.l2jmobius.gameserver.model.events.EventType.ON_CREATURE_SKILL_USE, ev -> journalSkillUse(livingBotId, p, (org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureSkillUse) ev), BotAiBootstrap.class));
					}
				}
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
				_geoAdapters.remove((int) _id);
				return;
			}
			if (BotAiConfig.SELF_TEST || !player.isOnline())
			{
				releaseGauges(); // M39: a detached bot must not haunt the histograms
				return; // selftest owns the FSM evidence; Wi 1.1 proved scheduling alone
			}
			final long now = System.currentTimeMillis();
			// M35b: the engine's own PK verdict is karma > 0 — poll it instead
			// of sampling at kill-scan time (a victim that fought back flips
			// print-time flags; Dûnumir read 2 white-looking kills, 1 PK).
			if (BotAiConfig.MURDERER_ENABLED && !_murderer && !player.isDead() && (player.getKarma() > 0))
			{
				_murderer = true;
				_murderAscendMs = now;
				_murderKills = 0;
				final long[] episode = _murderEpisode.computeIfAbsent(Long.valueOf(_id), k -> new long[]
				{
					now, 0L
				});
				// M41: one ASCENDS line per karma episode — adapter re-creation
				// (keep-warm churn) must not re-announce a running rampage.
				if (episode[0] == now)
				{
					LOGGER.info("BotAi murderer: bot=" + player.getName() + " ASCENDS (karma=" + player.getKarma() + ") — rampage until death");
				}
			}
			// M41 circuit breaker: a rampage that has claimed nothing for
			// MURDERER_LAPSE_MIN is a ghost chase, not a purge — the killer
			// lapses into hermitry (normal rotation while red; KarmaPolicy
			// keeps him out of towns). A claim re-arms the rampage instantly.
			if (_murderer)
			{
				final long[] episode = _murderEpisode.get(Long.valueOf(_id));
				_murderLapsed = (episode != null) && (episode[1] == 0L) && ((now - episode[0]) >= BotAiConfig.MURDERER_LAPSE_MIN * 60_000L);
			}
			else
			{
				_murderLapsed = false;
			}
			if (now - _l1LastMs >= BotAiConfig.L1_PERIOD_MS)
			{
				_l1LastMs = now;
				_l1Tick++;
				rescanTarget(player); // L1 (Wi 1.3) + focus protocol (Wi 1.4)
			}
			final L0CombatFsm.Transition t = _l0.step(_id, buildStimulus(player));
			if (t.state() != _lastState)
			{
				// M39: state gauge + oscillation (A -> B -> A within two ticks)
				holdState(t.state());
				if ((_statePrevPrev == t.state()) && (_lastState != null))
				{
					_oscCount.incrementAndGet();
				}
				_statePrevPrev = _lastState;
				// M35: the rampage ends exactly here — the murderer's death
				// zeroes karma on the spot and returns the bot to the normal
				// target rotation.
				if (_murderer && (t.state() == CombatState.DEAD) && (_lastState != CombatState.DEAD))
				{
					LOGGER.info("BotAi murderer: bot=" + player.getName() + " FELL after " + ((System.currentTimeMillis() - _murderAscendMs) / 1000L) + "s and " + _murderKills + " kill(s)" + (_murderLapsed ? " (lapsed hermit)" : "") + " — karma cleared, normal rotation");
					_murderer = false;
					_murderLapsed = false;
					_murderEpisode.remove(Long.valueOf(_id));
					player.setKarma(0);
					// M35c: persist the zero at once — the periodic character
					// save lags minutes, and a restart before it would resurrect
					// the rampage from the stale DB karma.
					player.storeMe();
					_murderKills = 0;
				}
				event(_lastState == CombatState.DEAD ? null : transitionEvent(t.state()), 0);
				if (BotAiConfig.ASSIST_SELF_TEST)
				{
					LOGGER.info("BotAi FSM bot=" + player.getName() + " " + _lastState + " -> " + t.state());
				}
				if (t.state() == CombatState.ENGAGE)
				{
					// §12.4 jitter; Wi 2.2: low-loyalty bots also dawdle before
					// following the party into the fight (orderDelayMs).
					// Armed ONCE per ENGAGE entry (was selftest-only and
					// would have deadlocked had it re-armed every tick).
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
			// Wi 2.6: the L2 goal drive — peace-time movement. Without a live
			// hostile the FSM idles, and idle hot bots stand at their
			// materialization spots ("Stuck?" findings, Wi 2.5).
			driveGoal(player, t);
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
			// M40: only enemies within sight of the fight count — the zerg at
			// 2000 units is not "outnumbering" this party (89% of retreat
			// signals were exactly that phantom).
			_lastEnemyCount = (int) candidates.stream().filter(c -> (c.hostility() != HostilityReason.NONE) && (c.distance() <= BotAiConfig.RETREAT_ENEMY_SIGHT)).count();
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
			// §8.6 (owner observation): towns are peace zones — no ambush rolls,
			// no hostile candidates, nothing that makes bots swing at each
			// other where guards live. Applies to every karma level.
			if (player.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.TOWN) || player.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.PEACE))
			{
				return new ArrayList<>();
			}
			final List<TargetFacts> candidates = new ArrayList<>();
			// Solo zerg-evasion: a lone bot surrounded by several distinct
			// parties holds fire — initiating there just feeds a rotating farm.
			final java.util.Set<Long> partiesNear = java.util.concurrent.ConcurrentHashMap.newKeySet();
			World.getInstance().forEachVisibleObjectInRange(player, Player.class, BotAiConfig.ATTENTION_RADIUS, p ->
			{
				if ((p == player) || !p.isOnline() || inSameParty(player, p))
				{
					return;
				}
				partiesNear.add(Long.valueOf(partyKeyOf(p, botIdOf(p))));
				final boolean contested = (_contestPartyKey != 0) && (System.currentTimeMillis() < _contestUntilMs) && (partyKeyOf(p, botIdOf(p)) == _contestPartyKey);
				HostilityReason reason = hostilityOf(player, p, contested);
				// M7 (tightens M6): on a hunt march ONLY self-defense engages.
				// Suppressing just AMBUSH/SPOT_CONTEST left grudge/war chains
				// re-freezing the march at crowd density — Orindil acquired a
				// fresh pursuit target every ~30s and crawled 4 u/s at 15k
				// from the boss. Anyone already aiming at us stays a target.
				if ((reason != HostilityReason.NONE) && (p.getTarget() != player) && huntMarchActive(player))
				{
					reason = HostilityReason.NONE;
				}
				// M15 (Torgar gank 13:13:23): opportunistic picks also stay off
				// the MEMBERS of a party currently fighting its boss — a 3-man
				// ambush slew the hunt leader two minutes into the Karuta
				// fight and the hunt dissolved without ever wiping. Meaningful
				// reasons (grudge/war) still apply.
				// M20: the whole MARCH is protected, not just the engaged tick —
				// the Queen Ant approach corridor (ant-nest zerg) ambushed
				// marchers at ~7k out until the crawl died (Joraeltha).
				if (((reason == HostilityReason.AMBUSH) || (reason == HostilityReason.SPOT_CONTEST) || (reason == HostilityReason.PK_HUNT)) && (huntMarchActive(p) || _rbEngaged.contains(Long.valueOf(partyKeyOf(p, botIdOf(p))))))
				{
					reason = HostilityReason.NONE;
				}
				if (reason == HostilityReason.NONE)
				{
					// Wi 4.6 (§9.4): Ketra/Varka axis — opposing factions on
					// their own anchors are enemies without war formalities.
					if (BotAiConfig.FACTION_AXIS_ENABLED
						&& com.livingworlds.botai.social.FactionAxis.inFactionZone(_presenceAnchor)
						&& com.livingworlds.botai.social.FactionAxis.hostile(com.livingworlds.botai.social.FactionAxis.of(standClanOf(_id)), com.livingworlds.botai.social.FactionAxis.of(standClanOf(botIdOf(p)))))
					{
						reason = HostilityReason.FACTION_ENEMY;
					}
					// Wi 4.5: map-based clan war — membership is the deterministic
					// map, Player.getClanId() is 0 for phantoms (setClan lesson).
					final MassState msL1 = _mass;
					if ((msL1 != null) && msL1.active)
					{
						final int myC = standClanOf(_id);
						final int theirC = standClanOf(botIdOf(p));
						if (((myC == msL1.clanA) && (theirC == msL1.clanB)) || ((myC == msL1.clanB) && (theirC == msL1.clanA)))
						{
							reason = HostilityReason.CLAN_WAR;
						}
					}
					// Wi 4.4 (§9.6): an active PK patrol may hunt a white
					// single/weak party — deliberate aggression, flag on us.
					if (pkHuntActive() && com.livingworlds.botai.mind.PkPlan.victimOk(p.getLevel(), p.getParty() != null ? p.getParty().getMemberCount() : 1, player.getLevel(), p.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.TOWN) || p.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.PEACE)))
					{
						reason = HostilityReason.PK_HUNT;
					}
					// Owner 2026-12-18: a punitive hunt our party opened on a weak spot
					// demander — deliberate aggression on a white target, karma on us.
					if (com.livingworlds.botai.social.ContestPunish.huntedBy(botIdOf(p), partyKeyOf(player, _id), System.currentTimeMillis()))
					{
						reason = HostilityReason.PK_HUNT;
					}
					// The same hunt is a location purge: every foreign player on
					// the hunted anchor is fair game while the window is open.
					if (com.livingworlds.botai.social.ContestPunish.huntedHere(_presenceAnchor, partyKeyOf(player, _id), System.currentTimeMillis()))
					{
						reason = HostilityReason.PK_HUNT;
					}
				}
				if (reason == HostilityReason.NONE)
				{
					// §9.7: a foreign party in range can still be ambushed
					// "just because" — one roll per minute window per party.
					reason = ambushIfRolled(player, p);
				}
				// M35: the murderer attacks EVERY foreign player in reach — the
				// purge goal outranks march protections, ambush economy and
				// legality alike, and only death changes it. M41: a lapsed
				// hermit is an ordinary red bot — normal legality applies.
				if (_murderer && !_murderLapsed)
				{
					reason = HostilityReason.MURDER;
				}
				candidates.add(new TargetFacts(p.getObjectId(), p.getLevel(), gearTierOf(p), classWeightOf(p), (int) player.calculateDistance2D(p), pct(p.getCurrentHp(), p.getMaxHp()), reason, false, p.getObjectId() == leaderTargetId, false));
			});
			// M35: a murderer never holds fire — zerg evasion is a mood the
			// rampage does not have.
			if ((!_murderer || _murderLapsed) && (player.getParty() == null) && (partiesNear.size() >= BotAiConfig.PVP_SOLO_PRESSURE_PARTIES))
			{
				_soloPressureMs = System.currentTimeMillis();
				candidates.clear();
				if ((System.currentTimeMillis() - _lastSoloPressureLogMs) > 60_000L)
				{
					_lastSoloPressureLogMs = System.currentTimeMillis();
					LOGGER.info("BotAi zerg-evasion: bot=" + player.getName() + " holds fire (" + partiesNear.size() + " parties in radius)");
				}
			}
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
			_ambushRolls.incrementAndGet(); // M39: the funnel's mouth
			if (com.livingworlds.botai.mind.AmbushRoll.triggers(aggression, advantage, risk, grudge, myLevel, theirLevel, tierGap, window + (_id & 0xFFFF)))
			{
				// 48h-soak follow-up: publishing the classification itself
				// flooded the journal at newbie-farm density (88% of lines —
				// pair-unique-per-window still explodes when 500 bots share a
				// few zones). The journal gets the ambush only when it converts
				// into a pursuit (see PURSUE_START below); the classification
				// stays what it is — a scoring input.
				_ambushFired.incrementAndGet(); // M39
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

		/** 48h-soak dashboard counters: meta carries the victim's flag state
		 * (1 = innocent victim, a PK; 0 = flagged/karma fight). */
		private void event(com.livingworlds.botai.events.BotEventType type, long targetId, double meta)
		{
			if (type != null)
			{
				_events.publish(new com.livingworlds.botai.events.BotEvent(type, _id, targetId, meta));
			}
		}

		private void updatePursuit(Player player, TargetFacts best)
		{
			final long nowMs = System.currentTimeMillis();
			final boolean visible = (best != null) && (best.targetId() == _intendedTargetId);
			// M30/M32: a flickering target refreshes the sighting clock forever —
			// budget the whole chain and force the break-off path (with its
			// M28 cooldown) when it runs out. M32 closes the escape found by the
			// 25-bot slice (Ithis: 155 pursue lines, zero caps): focus ticks that
			// clear the intended id must not restart the chain, and a one-tick
			// glimpse must not reset it either — the chain only ends when the bot
			// is fully disengaged (no id AND no pursuit latch) or the cap fires.
			if ((!_murderer || _murderLapsed) && ((_intendedTargetId != 0) || _pursuing))
			{
				if (_pursuitChainTargetId == 0L)
				{
					_pursuitChainTargetId = (_intendedTargetId != 0) ? _intendedTargetId : -1L;
					_pursuitChainStartMs = nowMs;
				}
				else if ((nowMs - _pursuitChainStartMs) > BotAiConfig.PURSUIT_CHAIN_MAX_MS)
				{
					final long capTarget = _pursuitChainTargetId;
					_pursuing = false;
					_pursuitLogged = false;
					_pursuitCooldownUntilMs = nowMs + BotAiConfig.PURSUIT_COOLDOWN_MS;
					_chainCaps.incrementAndGet(); // M39
					LOGGER.info("BotAi pursue: bot=" + player.getName() + " target=" + capTarget + " broke off (chain cap " + (BotAiConfig.PURSUIT_CHAIN_MAX_MS / 1000) + "s, cooldown " + (BotAiConfig.PURSUIT_COOLDOWN_MS / 1000) + "s)");
					event(com.livingworlds.botai.events.BotEventType.PURSUE_BREAK, capTarget > 0 ? capTarget : 0);
					_intendedTargetId = 0;
					_attackedTargetId = 0;
					_pursuitChainTargetId = 0L;
					return;
				}
			}
			else
			{
				_pursuitChainTargetId = 0L;
			}
			if (visible)
			{
				_lastSeenAtMs = nowMs;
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
			// M35: a fleeing victim does not tire the murderer out — caps and
			// break-offs are for mortals. M41: tireless is not endless — one
			// chase may run MURDERER_PURSUIT_MAX_SEC, then the rampage
			// switches victims instead of ghost-chasing a runner forever;
			// a lapsed hermit is a mortal with normal caps and cooldowns.
			final Pursuit.Verdict v;
			if (_murderer && !_murderLapsed)
			{
				v = ((_lastSeenAtMs > 0) && (elapsed > BotAiConfig.MURDERER_PURSUIT_MAX_SEC * 1000L)) ? Pursuit.Verdict.BREAK : Pursuit.Verdict.CONTINUE;
			}
			else
			{
				v = Pursuit.decide(false, _pursuing || (_lastSeenAtMs > 0), elapsed, pursuitCap);
			}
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
					// the ambush becomes a world fact only now that it moved
					if ((_bestTarget != null) && (_bestTarget.hostility() == HostilityReason.AMBUSH))
					{
						event(com.livingworlds.botai.events.BotEventType.AMBUSH_STARTED, _intendedTargetId);
					}
				}
			}
			else if (_pursuing)
			{
				_pursuing = false;
				_pursuitLogged = false;
				_pursuitCooldownUntilMs = System.currentTimeMillis() + BotAiConfig.PURSUIT_COOLDOWN_MS;
				LOGGER.info("BotAi pursue: bot=" + player.getName() + " target=" + _intendedTargetId + " broke off (pursuitMaxSec=" + pursuitCap + ", cooldown " + (BotAiConfig.PURSUIT_COOLDOWN_MS / 1000) + "s)");
				event(com.livingworlds.botai.events.BotEventType.PURSUE_BREAK, _intendedTargetId);
			}
		}

		private void applyFocusProtocol(Player player, TargetFacts ownBest)
		{
			_focusAdopted = false;
			// M28: during the post-break cooldown the bot acquires no new
			// hostile — the goal layer finally gets a turn (farming, travel).
				if ((ownBest != null) && ((_murderer && !_murderLapsed) || (System.currentTimeMillis() >= _pursuitCooldownUntilMs)))
				{
					counterInc(_hostPicked, ownBest.hostility()); // M39: what actually drives PvP
				}
			_intendedTargetId = ((ownBest != null) && ((_murderer && !_murderLapsed) || (System.currentTimeMillis() >= _pursuitCooldownUntilMs))) ? ownBest.targetId() : 0;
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
			// A partyless bot IS a party of one: keying it as 0 collapsed all
			// solo bots into a single presence record (anchors=1 forever,
			// C5 evidence lost — found in Phase 2 shakedown).
			return (party != null) && (party.getLeader() != null) ? party.getLeader().getObjectId() : botId;
		}

		private static HostilityReason hostilityOf(Player self, Player other, boolean contested)
		{
			// Wi 2.3: full §4.3 table; Wi 4.1 feeds the contested flag from the
			// spot-claim layer (§9.1) when an ultimatum was issued and honored.
			final boolean war = (self.getClan() != null) && (other.getClan() != null) && self.getClan().isAtWarWith(other.getClan());
			final int grudge = _grudges == null ? 0 : _grudges.openSeverityFor(self.getObjectId(), other.getObjectId());
			return com.livingworlds.botai.layers.HostilityVerdict.classify(war, grudge, contested, other.getPvpFlag(), false, other.getKarma()).reason();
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
				final boolean retreat = RetreatSignal.shouldRetreat(hpSum / members, leaderAlive, alive, _lastEnemyCount);
				// M40: count retreat EPISODES by source (rising edge) — the M39
				// version ticked on every healthy party, labelling calm as
				// "outnumbered" (356k in 12 min of almost-peaceful boot).
				if (retreat && !_retreatWas)
				{
					if ((hpSum / members) < BotAiConfig.RETREAT_HP_PCT)
					{
						_retreatHp.incrementAndGet();
					}
					else if (!leaderAlive)
					{
						_retreatLeader.incrementAndGet();
					}
					else
					{
						_retreatOutnumbered.incrementAndGet();
					}
				}
				_retreatWas = retreat;
				b.retreatSignal(retreat);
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

		/** Wi 2.9: anchors benched at runtime — stuck strikes from any bot accumulate
	 * here; 3 strikes make the anchor off-limits for everyone this run. */
	private static final java.util.concurrent.ConcurrentHashMap<String, Integer> ANCHOR_STRIKES = new java.util.concurrent.ConcurrentHashMap<>();

	private static void benchStrike(String anchorName)
	{
		final int n = ANCHOR_STRIKES.merge(anchorName, 1, Integer::sum);
		if (n == 3)
		{
			ANCHOR_BENCH_AT.put(anchorName, System.currentTimeMillis());
			LOGGER.warning("BotAi travel: anchor " + anchorName + " benched (3 stuck strikes this run)");
		}
	}

	/** Wi 4.10: bench has a retry-TTL — the anchor gets a second chance. */
	private static boolean isBenched(String anchorName)
	{
		// Owner 2026-12-18: contest-withdraw bench (stream divert) shares this gate.
		if (com.livingworlds.botai.social.ContestPunish.withdrawBenched(anchorName, System.currentTimeMillis()))
		{
			return true;
		}
		// M11: persistent dead anchor — a self-edge with fails and no passes
		// survives restarts in geo-learned.json; the in-memory 3-strike bench
		// resets every boot and 100+ bots re-burn the journey (wastelands-1:
		// 118 cannot-path fails per 10 min). Any walked arrival clears it.
		if ((_geoLearned != null) && _geoLearned.edgeBlocked(anchorName, anchorName, 5))
		{
			return true;
		}
		if (ANCHOR_STRIKES.getOrDefault(anchorName, 0) < 3)
		{
			return false;
		}
		final Long at = ANCHOR_BENCH_AT.get(anchorName);
		if ((at == null) || !_healerBenchRetry(anchorName, at))
		{
			return true;
		}
		// TTL elapsed: lift the bench so the pool can pick it again.
		ANCHOR_STRIKES.remove(anchorName);
		ANCHOR_BENCH_AT.remove(anchorName);
		LOGGER.info("BotAi geo: bench lifted for " + anchorName + " (retry TTL)");
		return false;
	}

	private static boolean _healerBenchRetry(String anchorName, long benchedAtMs)
	{
		if (_geoHealer == null)
		{
			return System.currentTimeMillis() - benchedAtMs >= BotAiConfig.ANCHOR_BENCH_RETRY_MIN * 60_000L;
		}
		return !_geoHealer.anchorBenchActive(anchorName, benchedAtMs, System.currentTimeMillis());
	}

		/**
		 * A-fix (Kelyr episode, 2026-12-18): the leader carries the hunt after
		 * a party break — his solo key is his botId while the hunt key is his
		 * objectId, so a plain lookup lost the hunt the moment the engine
		 * dissolved the party mid-march. A live party thinned below the raid
		 * minimum abandons the hunt instead of raiding solo.
		 */
		/** M6: does this bot's party carry a live hunt right now? */
		private boolean huntMarchActive(Player player)
		{
			final long pk = partyKeyOf(player, _id);
			return _hunts.containsKey(Long.valueOf(pk)) || _hunts.containsKey(Long.valueOf(player.getObjectId()));
		}

		private Hunt huntFor(Player player)
		{
			// Remove under the key the hunt was FOUND under: a plain member
			// resolves the hunt by the leader's key, and removing by his own
			// objectId missed the map entry — the abandon then re-logged on
			// every tick (Lyror: 291 lines in one hour).
			long key = partyKeyOf(player, _id);
			Hunt hunt = _hunts.get(key);
			if (hunt == null)
			{
				key = player.getObjectId();
				hunt = _hunts.get(key);
			}
			if (hunt == null)
			{
				return null;
			}
			final int members = (player.getParty() != null) && (player.getParty().getLeader() != null) ? player.getParty().getMemberCount() : 1;
			if (!com.livingworlds.botai.director.RbPlan.carryHunt(members))
			{
				if (hunt.members().isEmpty())
				{
					// No member snapshot (legacy entry): abandon as before.
					if (_hunts.remove(key) != null)
					{
						_rbEngaged.remove(key);
						LOGGER.info("BotAi rb-hunt: party of " + player.getName() + " broke below raid minimum (" + members + " members) — hunt abandoned");
					}
				}
				else
				{
					// M9 (eager migration): waiting for the key to die costs a
					// full assign-scan cycle — meanwhile the splinter party
					// thinks the hunt is gone and GK-jumps off to farm anchors
					// (Tordoth: +75k units away from the boss in 135s). Migrate
					// NOW to the live party that kept the core.
					final java.util.Map<Long, java.util.Set<Long>> live = new java.util.HashMap<>();
					for (Map.Entry<Long, Player> he : hotBots().entrySet())
					{
						final Player hp = he.getValue();
						if ((hp != null) && hp.isOnline() && (hp.getParty() != null))
						{
							final java.util.Set<Long> ids = live.computeIfAbsent(Long.valueOf(LivingBotAdapter.partyKeyOf(hp, he.getKey())), k -> new java.util.HashSet<>());
							for (Player m : hp.getParty().getMembers())
							{
								ids.add(Long.valueOf(m.getObjectId()));
							}
						}
					}
					final Long mig = com.livingworlds.botai.director.RbPlan.migrateHuntTarget(key, hunt.members(), com.livingworlds.botai.config.BotAiConfig.RB_HUNT_MIN_MEMBERS, live, _hunts.keySet());
				if ((mig != null) && (_hunts.remove(key) != null))
				{
					_rbEngaged.remove(key);
					_hunts.put(mig, hunt);
					_hfMigrated.incrementAndGet(); // M39
					// M19: the new carrier's members stay engine-hot.
					pinHuntMembers(hunt.members(), true);
					LOGGER.info("BotAi rb-hunt: party=" + key + " thinned, hunt eagerly migrated to party=" + mig + " (" + hunt.anchorKey() + ")");
				}
				}
				// The shell itself stops marching (no suicide solo raids).
				return null;
			}
			return hunt;
		}

		/** Wi 2.6 §4.4: re-evaluate the goal, travel to the farm anchor, farm monsters. */
		private void driveGoal(Player player, L0CombatFsm.Transition t)
		{
			// §9.8: presence is a fact about position, not about mood — update
			// on every tick (self-throttled), fighting or not.
			updatePresence(player);
			// Rotating-killer anti-camp: count MY deaths per anchor; a crowd
			// taking turns dodges the engine's per-killer camp guard entirely.
			final boolean deadNow = player.isDead();
			if (deadNow && !_wasDead)
			{
				onMyDeath(player);
			}
			_wasDead = deadNow;
			// M35: a murderer has exactly one goal — clearing the location of
			// foreign players. No farming, no travel, no ultimatums, no hunts:
			// combat acquisition (MURDER reason) and pursuit do the rest.
			// M41: a lapsed hermit returns to the normal goal rotation while red.
			if (_murderer && !_murderLapsed)
			{
				return;
			}
			final boolean peaceful = (t.state() == CombatState.IDLE) || (t.state() == CombatState.PATROL);
			final long now = System.currentTimeMillis();
			// Owner 2026-12-18: a globally benched anchor disperses its crowd —
			// standing on it forever is how the benched spot kept its queue.
			if (peaceful && (_anchor != null) && isBenched(_anchor.name()) && (now >= _evictNextMs))
			{
				_evictNextMs = now + 60_000L;
				final String benchedName = _anchor.name();
				if (repickAnchor(player, benchedName, false))
				{
					LOGGER.info("BotAi travel: bot=" + player.getName() + " evicted from benched " + benchedName + ", re-picked " + _anchor.name());
				}
			}
			if (peaceful && com.livingworlds.botai.mind.GoapLite.reevalDue(_goalChangedMs, now))
			{
				final com.livingworlds.botai.mind.Goal next = com.livingworlds.botai.mind.GoapLite.pickGoal(new com.livingworlds.botai.mind.GoalFacts(1.0, 0, 0, 0, pct(player.getCurrentHp(), player.getMaxHp()), 0, _profile == null ? 0.5 : _profile.aggression(), (_bestTarget != null) ? 1.0 : 0.0, anchorDistance(player) / 10));
				if ((next == com.livingworlds.botai.mind.Goal.FARM_SPOT) && !_anchors.isEmpty())
				{
					// §9.8: occupancy-aware re-choice; own party excluded
					final var occ = _presence == null ? java.util.Map.<String, Integer>of() : _presence.snapshot(now).occupancyExcept(partyKeyOf(player, _id));
					// 48h-soak fix: this layer ignored the travel layer's
					// bad/benched anchors and re-picked the unreachable spot
					// on every reeval — a pathfinding loop (GeoNode churn).
					java.util.List<com.livingworlds.botai.mind.Anchor> usable = _anchors;
					if (!_badAnchorsUntil.isEmpty() || !ANCHOR_STRIKES.isEmpty())
					{
						usable = new java.util.ArrayList<>();
						for (com.livingworlds.botai.mind.Anchor a : _anchors)
						{
							if (!anchorBad(a.name(), now) && !isBenched(a.name()))
							{
								usable.add(a);
							}
						}
					}
					final var candidate = usable.isEmpty() ? null : com.livingworlds.botai.mind.SpotPicker.pick(usable, player.getLevel(), occ, player.getX(), player.getY(), player.getZ());
					if ((candidate != null) && (_anchor == null || !candidate.name().equals(_anchor.name())))
					{
						_anchor = candidate;
						LOGGER.info("BotAi goal: bot=" + player.getName() + " re-picks anchor " + candidate.name() + " (occupancy " + occ.getOrDefault(candidate.name(), 0) + ")");
					}
				}
				if ((next != _goal) || !_goalPublished)
				{
					_goal = next;
					retuneGoal(next);
					_goalPublished = true;
					_goalChangedMs = now;
					_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.GOAL_CHANGE, _id, 0, next.ordinal()));
				}
			}
			// Wi 4.2/4.3 (§9.2): an assigned party hunts its boss instead of farming.
			final Hunt hunt = huntFor(player);
			// F1 (Coreus episode, 2026-12-18): an assigned hunt outranks war-zone
			// noise — pursue/engage cycles in agony starved the party's hunt to
			// death; only RETREAT/DEAD still win (survival stays with the FSM).
			if (!com.livingworlds.botai.director.RbPlan.huntTravels(hunt != null, t.state()) && (!peaceful || (_goal != com.livingworlds.botai.mind.Goal.FARM_SPOT)))
			{
				return;
			}
			final com.livingworlds.botai.mind.Goal huntGoal = (hunt != null) && hunt.epic() ? com.livingworlds.botai.mind.Goal.EPIC_RUSH : com.livingworlds.botai.mind.Goal.RAID_BOSS;
			if (hunt != null)
			{
				if (_goal != huntGoal)
				{
					_goal = huntGoal;
					retuneGoal(huntGoal);
					_goalPublished = true;
					_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.GOAL_CHANGE, _id, 0, _goal.ordinal()));
				}
				final long rdx = player.getX() - hunt.x();
				final long rdy = player.getY() - hunt.y();
				final int rbDist = (int) Math.sqrt((rdx * rdx) + (rdy * rdy));
				if (rbDist > 1500)
				{
					if ((now - _travelLoggedMs) > 60_000L)
					{
						_travelLoggedMs = now;
						LOGGER.info("BotAi goal: bot=" + player.getName() + " travels to " + hunt.anchorKey() + " (" + hunt.name() + ", " + rbDist + " units)");
					}
					// M10 (Belaryr trio): straight-line chunked travel walks into
					// water/cliffs and the bot stands for good (8 min at 79k).
					// Reachability pre-check + progress watchdog; on a dead path
					// GK-jump into the boss's neighbourhood (not onto its face).
					if ((now - _huntTravelCheckMs) >= 3_000L)
					{
						_huntTravelCheckMs = now;
						// M25 (Lyrdoth: 12 min hovering at 1544 with the attack
						// gate at 1500): track distance-to-boss progress — an
						// orbiting carrier keeps its coordinates moving so the
						// delta check never fires, but the radius never shrinks.
						if (rbDist < (_bestRbDist - 200))
						{
							_bestRbDist = rbDist;
							_bestRbDistMs = now;
						}
						else if (_bestRbDist == Integer.MAX_VALUE)
						{
							_bestRbDist = rbDist;
							_bestRbDistMs = now;
						}
						final boolean pathable = org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().canMoveToTarget(player, new Location(hunt.x(), hunt.y(), hunt.z()));
						final boolean stalled = (_lastHuntTravelPos != null) && (Math.abs(player.getX() - _lastHuntTravelPos[0]) + Math.abs(player.getY() - _lastHuntTravelPos[1]) < 150);
						_lastHuntTravelPos = new int[]
						{
							player.getX(), player.getY()
						};
						if (stalled)
						{
							_huntStallStrikes++;
						}
						else
						{
							_huntStallStrikes = 0;
						}
						// M21: within the last-10k A* zone the straight-line
						// canMoveToTarget check lies (tunnels) — trust only the
						// real no-progress watchdog there; far range keeps the
						// pre-check.
						if (((_huntStallStrikes >= 2) || (!pathable && (rbDist > 10_000)) || com.livingworlds.botai.director.RbPlan.distanceProgressStale(now - _bestRbDistMs, rbDist, 1500)) && ((now - _lastHuntGkMs) > 60_000L))
						{
							_lastHuntGkMs = now;
							_huntStallStrikes = 0;
							_lastHuntTravelPos = null;
							_bestRbDist = Integer.MAX_VALUE;
							_bestRbDistMs = 0L;
							// M14 (Aelvenvyn cycle): an 1800-short landing with the
							// boss's Z is an invalid cell for isolated bosses — the
							// engine relocated him 26k away and the GK looped. The
							// boss's own live cell is valid by definition; land on
							// it with the travel-layer jitter pattern.
							// M17 (Draais/Core bounce): an EPIC's cell sits inside an
							// instance-zone room — the engine silently bounces the
							// teleport and the bot re-GKs every tick. Epics land on
							// the nearest farm anchor (tower interiors are walkable
							// — bots farm them) and chunk-walk the remainder.
							final int j = ((int) (_id % 5) - 2) * 120;
							if (hunt.epic() && (_anchors != null) && !_anchors.isEmpty())
							{
								com.livingworlds.botai.mind.Anchor near = null;
								int best = Integer.MAX_VALUE;
								for (com.livingworlds.botai.mind.Anchor a : _anchors)
								{
									final int dd = Math.abs(a.x() - hunt.x()) + Math.abs(a.y() - hunt.y());
									if (dd < best)
									{
										best = dd;
										near = a;
									}
								}
								if (near != null)
								{
									player.teleToLocation(new Location(near.x() + j, near.y() - j, near.z()), false);
									LOGGER.info("BotAi travel: bot=" + player.getName() + " GK-jumps near " + hunt.anchorKey() + " via " + near.name() + " (epic approach)");
									return;
								}
							}
							player.teleToLocation(new Location(hunt.x() + j, hunt.y() - j, hunt.z()), false);
							LOGGER.info("BotAi travel: bot=" + player.getName() + " GK-jumps onto " + hunt.anchorKey() + " (" + rbDist + " units, " + (pathable ? "stalled" : "no foot path") + ")");
							return;
						}
					}
					// M21 (Queen Ant lesson): the last 10k go to the engine's
					// A* as ONE full-leg MOVE_TO — straight 1500-chunks cut
					// through rock and dungeon crawlers died at ~7k forever.
					// Re-issue only when the boss moved or the bot stopped;
					// the M10 stall watchdog still guards this mode.
					if (rbDist <= 10_000)
					{
						// M22a: re-issuing MOVE_TO every tick while the bot
						// stands restarts the A* before it yields a path —
						// Belras sat 6718 units out for 241s at exactly 0 u/s.
						// Re-issue at most every 10s unless the boss moved.
						final boolean sameLeg = (_lastFullLeg != null) && (Math.abs(_lastFullLeg[0] - hunt.x()) + Math.abs(_lastFullLeg[1] - hunt.y()) < 500);
						if (!sameLeg || (!player.isMoving() && ((now - _lastFullLegMs) > 10_000L)))
						{
							_lastFullLeg = new int[]
							{
								hunt.x(), hunt.y(), hunt.z()
							};
							_lastFullLegMs = now;
							player.getAI().setIntention(Intention.MOVE_TO, new Location(hunt.x(), hunt.y(), hunt.z()));
						}
						return;
					}
					// Chunked travel: a single MOVE_TO over 20-90k units is not
					// pathed by the engine (Valakas runs stood still for 5 min);
					// step toward the target in 1500-unit waypoints.
					final double dirX = (hunt.x() - player.getX()) / (double) rbDist;
					final double dirY = (hunt.y() - player.getY()) / (double) rbDist;
					final int stepX = player.getX() + (int) (dirX * 1500);
					final int stepY = player.getY() + (int) (dirY * 1500);
					player.getAI().setIntention(Intention.MOVE_TO, new Location(stepX, stepY, hunt.z()));
					return;
				}
				// §9.2 contest: a rival hunter party at the boss — ultimatum once, then PvP via L1
				final long myParty = partyKeyOf(player, _id);
				final long[] rival = new long[1];
				World.getInstance().forEachVisibleObjectInRange(player, Player.class, 2000, p ->
				{
					if ((p == player) || !p.isOnline() || inSameParty(player, p))
					{
						return;
					}
					final Hunt theirHunt = _hunts.get(partyKeyOf(p, botIdOf(p)));
					if ((theirHunt != null) && (theirHunt.bossId() == hunt.bossId()))
					{
						rival[0] = partyKeyOf(p, botIdOf(p));
					}
				});
				if (rival[0] != 0)
				{
					if ((_claims != null) && _claims.openUltimatum(hunt.anchorKey(), myParty, rival[0], now))
					{
						LOGGER.info("BotAi rb-contest: party=" + myParty + " vs party=" + rival[0] + " at " + hunt.anchorKey() + " (" + hunt.name() + ")");
						for (Player b : hotBots().values())
						{
							final long bp = partyKeyOf(b, botIdOf(b));
							if ((bp == rival[0]) || (bp == myParty))
							{
								b.sendMessage("[Рейд] " + hunt.name() + ": не мешайте!");
							}
						}
					}
					_contestPartyKey = rival[0];
					_contestUntilMs = now + 120_000L;
					// B-fix (Kelyr episode, 2026-12-18): no return — both
					// parties race the boss (as live L2 does); the contest
					// window above arms L1, which fires when it is not
					// zerg-suppressed. The old return deadlocked two
					// suppressed parties into a silent stand-off.
				}
				// attack the boss (PvE path; farmNearestMonster skips isRaid)
				if (!player.isAttackingNow() && !(player.getTarget() instanceof org.l2jmobius.gameserver.model.actor.instance.RaidBoss) && !(player.getTarget() instanceof org.l2jmobius.gameserver.model.actor.instance.GrandBoss))
				{
					World.getInstance().forEachVisibleObjectInRange(player, org.l2jmobius.gameserver.model.actor.instance.Monster.class, 2500, mb ->
					{
						if ((mb.getId() == hunt.bossId()) && !mb.isDead() && (player.getTarget() != mb) && (mb.isRaid() || hunt.epic()))
						{
							player.setTarget(mb);
							player.getAI().setIntention(Intention.ATTACK, mb);
						}
					});
				}
				// D4 (0-rb-kill root, 2026-12-18): the engine phantom AI casts
				// no skills on raid bosses — physical swings alone never break
				// boss regen (3 engages, 0 kills journal-wide). Cast an
				// offensive skill on our own cadence; never interrupt mid-cast.
				final org.l2jmobius.gameserver.model.actor.instance.Monster boss = (player.getTarget() instanceof org.l2jmobius.gameserver.model.actor.instance.Monster) ? (org.l2jmobius.gameserver.model.actor.instance.Monster) player.getTarget() : null;
				if ((boss != null) && (boss.getId() == hunt.bossId()) && !boss.isDead() && com.livingworlds.botai.director.RbPlan.bossCastDue(player.isCastingNow(), now, _lastBossCastMs, 3_000L))
				{
					// M27 (Ashor on Zyrnna): the first viable ONE-skill can be a
					// debuff ("Slow") — raid bosses resist them by level, so the
					// GCD burned for nothing every 6s. Damage skills win; any
					// viable skill stays the fallback.
					org.l2jmobius.gameserver.model.skill.Skill chosen = null;
					for (org.l2jmobius.gameserver.model.skill.Skill sk : player.getSkills().values())
					{
						if ((sk == null) || sk.isPassive() || sk.isToggle() || !sk.isActive() || (sk.getTargetType() != org.l2jmobius.gameserver.model.skill.targets.TargetType.ONE))
						{
							continue;
						}
						if (player.getCurrentMp() < (sk.getMpConsume() * 2))
						{
							continue;
						}
						if (sk.isDamage())
						{
							chosen = sk;
							break;
						}
						if (chosen == null)
						{
							chosen = sk;
						}
					}
					if (chosen != null)
					{
						player.doCast(chosen, boss, null);
						_lastBossCastMs = now;
					}
				}
				return;
			}
			// Wi 4.5 (§12.5): the officer's rally — grace, GK jump, muster.
			final MassState ms = _mass;
			final int myClan = standClanOf(_id);
			if ((ms != null) && ((myClan == ms.clanA) || (myClan == ms.clanB)))
			{
				final long myParty = partyKeyOf(player, _id);
				final java.util.Set<Long> mine = myClan == ms.clanA ? ms.assembledA : ms.assembledB;
				if (!ms.active)
				{
					if ((now >= ms.callMs + BotAiConfig.ASSEMBLY_GRACE_MIN * 60_000L) && !mine.contains(myParty) && !player.isDead() && (_intendedTargetId == 0))
					{
						// GK pattern: gatekeeper jump to the front (§9.8 A5)
						final int jitter = (int) ((_id % 7) - 3) * 90;
						player.teleToLocation(new Location(ms.rx + jitter, ms.ry - jitter, ms.rz), false);
						mine.add(myParty);
						LOGGER.info("BotAi mass: party=" + myParty + " (clan " + myClan + ") assembles at " + ms.rally + " via GK");
					}
					return; // mustering: finish the current hook inside the grace
				}
				// active battle: at the front already; the war reason below arms L1
				if (_goal != com.livingworlds.botai.mind.Goal.CONTEST_SPOT)
				{
					_goal = com.livingworlds.botai.mind.Goal.CONTEST_SPOT;
					retuneGoal(_goal);
					_goalPublished = true;
					_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.GOAL_CHANGE, _id, 0, _goal.ordinal()));
				}
			}
			// Wi 4.4 (§9.6): PK patrol — roll, travel to a busy foreign anchor,
			// hunt whites through the L1 PK_HUNT reason, timebox the window.
			if ((now >= _pkPatrolNextRollMs) && !pkHuntActive() && (_intendedTargetId == 0))
			{
				_pkPatrolNextRollMs = now + 60_000L;
				final long myParty = partyKeyOf(player, _id);
				final double aggr = _profile == null ? 0.5 : _profile.aggression();
				if (com.livingworlds.botai.mind.PkPlan.shouldPatrol(aggr, myParty, (int) (now / 60_000L), _pkPatrols.size(), BotAiConfig.PK_HUNT_PER_PARTY_PER_HOUR)
					&& com.livingworlds.botai.mind.PkPlan.cooldownOk(myParty, now, _pkPatrolEnd, BotAiConfig.PK_HUNT_COOLDOWN_MIN * 60_000L))
				{
					final var occ = _presence == null ? java.util.Map.<String, Integer>of() : _presence.snapshot(now).occupancyExcept(myParty);
					final java.util.List<com.livingworlds.botai.mind.PkPlan.AnchorOpt> pool = new java.util.ArrayList<>();
					for (com.livingworlds.botai.mind.Anchor a : _anchors)
					{
						pool.add(new com.livingworlds.botai.mind.PkPlan.AnchorOpt(a.name(), a.minLevel(), a.maxLevel(), a.x(), a.y()));
					}
					final var target = com.livingworlds.botai.mind.PkPlan.pickAnchor(pool, occ, player.getLevel(), player.getX(), player.getY());
					if (target != null)
					{
						_pkPatrolUntilMs = now + BotAiConfig.PK_HUNT_WINDOW_MIN * 60_000L;
						_pkPatrols.put(myParty, _pkPatrolUntilMs);
						_pkPatrolAnchor = target.name();
						for (com.livingworlds.botai.mind.Anchor a : _anchors)
						{
							if (a.name().equals(target.name()))
							{
								_anchor = a;
								break;
							}
						}
						LOGGER.info("BotAi pk-patrol: bot=" + player.getName() + " (party=" + myParty + ") hunts " + target.name() + " for " + BotAiConfig.PK_HUNT_WINDOW_MIN + " min");
					}
				}
			}
			if ((_pkPatrolUntilMs > 0) && (now >= _pkPatrolUntilMs))
			{
				// window closed: cooldown starts
				_pkPatrolEnd.put(partyKeyOf(player, _id), now);
				_pkPatrols.remove(partyKeyOf(player, _id));
				_pkPatrolUntilMs = 0;
				_pkPatrolAnchor = null;
				LOGGER.info("BotAi pk-patrol: bot=" + player.getName() + " returns to farming");
			}
			// Wi 5.6 fix: the success side of geo-learning — a finished leg
			// proves its edge with the REAL travel time and the arrival cell
			// feeds the anchor EMA drift. GK/teleport legs prove nothing about
			// walkability, so they record the arrival only.
			if ((anchorDistance(player) <= 1500) && (_travelLegFrom != null) && (_anchor != null) && (_geoLearned != null))
			{
				if (!_travelLegGk && !_travelLegFrom.equals(_anchor.name()) && ((now - _travelLegStartMs) < 30 * 60_000L))
				{
					_geoLearned.edgeSucceeded(_travelLegFrom, _anchor.name(), now - _travelLegStartMs);
				}
				_geoLearned.arrival(_anchor.name(), player.getX(), player.getY());
				_travelLegFrom = null;
			}
			// travel when far from the anchor; farm the nearest monster when on it
			if (anchorDistance(player) > 1500)
			{
				if (_travelLegFrom == null)
				{
					_travelLegFrom = nearestAnchorName(player.getX(), player.getY());
					_travelLegStartMs = now;
					_travelLegGk = false;
				}
				if ((now - _travelLoggedMs) > 60_000L)
				{
					_travelLoggedMs = now;
					LOGGER.info("BotAi goal: bot=" + player.getName() + " travels to " + _anchor.name() + " (" + anchorDistance(player) + " units)");
				}
				// Wi 2.9 stuck detection: 3-second cadence; two no-move strikes
				// bench the anchor for this bot and trigger a re-pick.
				// A fighting bot stands still by design: never accrue stuck
				// strikes in combat (the 4h run benched all 79 anchors this way).
				// Wi 5.6 s2: credit the escape vector once the bot actually
				// moves away from the wedge point (90s confirmation window).
				if (_lastEscVec != null)
				{
					if ((now - _lastEscAt) > 90_000L)
					{
						_lastEscVec = null; // window closed, no credit
					}
					else if ((Math.abs(player.getX() - _lastEscX) + Math.abs(player.getY() - _lastEscY)) > 200)
					{
						_geoLearned.escapeFreed(_lastEscVec[0], _lastEscVec[1], _lastEscVec[2], _lastEscVec[3]);
						LOGGER.info("BotAi geo: escape freed bot=" + player.getName() + " (vec " + _lastEscVec[2] + "," + _lastEscVec[3] + ")");
						_lastEscVec = null;
					}
				}
				if (player.isInCombat())
				{
					_stuckStrikes = 0;
					_lastTravelPos = null;
					_travelCheckMs = now;
				}
				else if ((now - _travelCheckMs) >= 3000L)
				{
					_travelCheckMs = now;
				if ((_geoHealer != null) && !player.isInCombat())
				{
					// Wi 5.7 fix: the flag must be the engine's own move
					// intention. Hardcoded true made every stationary
					// non-combat bot (farm wait, REGROUP, GK cooldown) look
					// stuck: 8 strikes -> teleport/demote churn. A bot the
					// engine is NOT moving is idle by choice, not stuck.
					_geoHealer.observe((int) _id, player.getX(), player.getY(), player.getZ(), player.isMoving(), now);
				}
					final int[] at =
					{
						player.getX(), player.getY(), player.getZ()
					};
					if ((_lastTravelPos != null) && (Math.abs(at[0] - _lastTravelPos[0]) + Math.abs(at[1] - _lastTravelPos[1]) < 150))
					{
						// M12 (Orinnor carousel): a bot already AT its anchor is
						// farming or waiting out a pull pause by choice — only a
						// mid-journey standstill is a wedge. Without this the
						// detector read every farm idle as "stuck" and the bot
						// repicked across the map (46 fails / 10 min).
						if (anchorDistance(player) <= 1000)
						{
							_stuckStrikes = 0;
							_lastTravelPos = null;
						}
						else if (++_stuckStrikes >= 2)
						{
							// D5: a fresh repick needs its walk window — without
							// this the handler re-fired every 500ms (104/min).
							if ((now - _failRepickMs) < 5_000L)
							{
								return;
							}
							_failRepickMs = now;
							final String bad = _anchor.name();
							// M26c: the stalled destination is LOCAL (a walk-range
							// target whose A* went silent) — arrive by GK instead
							// of repicking across the map; locality beats churn.
							final double sdist = java.lang.Math.hypot(_anchor.x() - player.getX(), _anchor.y() - player.getY());
							if (BotAiConfig.TRAVEL_GK && (sdist > 1200) && (sdist <= BotAiConfig.TRAVEL_WALK_MAX) && ((now - _lastGkMs) > 60_000L))
							{
								_lastGkMs = now;
								_travelLegGk = true;
								_stuckStrikes = 0;
								_lastTravelPos = null;
								final int j = ((int) (_id % 5) - 2) * 120;
								player.teleToLocation(new Location(_anchor.x() + j, _anchor.y() - j, _anchor.z()), false);
								LOGGER.info("BotAi travel: bot=" + player.getName() + " walk to " + bad + " stalled, GK to it (" + (long) sdist + " units)");
								return;
							}
							markAnchorBad(bad, now);
							benchStrike(bad);
							_stuckStrikes = 0;
							_lastTravelPos = null;
							// D3: exclude the failed anchor — the relaxation ladder
							// clears personal bads and hands the same spot back.
							if (repickAnchor(player, bad))
							{
								LOGGER.info("BotAi travel: bot=" + player.getName() + " stuck at " + bad + ", re-picked " + _anchor.name());
								// M30: a third stuck-repick inside 10 minutes means
								// the ladder is feeding on itself — arrive directly.
								if ((now - _stuckStormStartMs) > 600_000L)
								{
									_stuckStormStartMs = now;
									_stuckStormCount = 1;
								}
								else if (++_stuckStormCount >= 3)
								{
									_stuckStormCount = 0;
									_stuckStormStartMs = 0L;
									final int j = ((int) (_id % 5) - 2) * 120;
									player.teleToLocation(new Location(_anchor.x() + j, _anchor.y() - j, _anchor.z()), false);
									_travelLegGk = true;
									LOGGER.info("BotAi travel: bot=" + player.getName() + " stuck storm — direct arrival at " + _anchor.name());
								}
							}
							return;
						}
					}
					else
					{
						_stuckStrikes = 0;
					}
					_lastTravelPos = at;
				}
				// Wi 2.9: pre-check reachability instead of greasing a wall
				// forever; MOVE_TO throttled so the engine's path AI can work.
				if ((now - _lastMoveToMs) >= 2000L)
				{
					_lastMoveToMs = now;
					final Location dest = new Location(_anchor.x(), _anchor.y(), _anchor.z());
					if (!GeoEngine.getInstance().canMoveToTarget(player, dest))
					{
						final String bad = _anchor.name();
						final double dist = java.lang.Math.hypot(_anchor.x() - player.getX(), _anchor.y() - player.getY());
						// M26b: mid-range destinations walk on the engine's A*
						// (curves around obstacles; the stuck detector escalates
						// if it truly can't). Only long relocations may GK.
						if (dist <= BotAiConfig.TRAVEL_WALK_MAX)
						{
							// M26b: no straight line, but the engine's A* curves
							// around obstacles; the stuck detector escalates to
							// nudge/repick if it truly can't.
							player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, dest));
						}
						else if (BotAiConfig.TRAVEL_GK && ((now - _lastGkMs) > 60_000L))
						{
							// Wi 5.6: try a learned route through the anchor graph
							// first — a proven multi-hop walk beats a GK jump and
							// grows the store's statistics.
							if (_geoRouter != null)
							{
								final String near = nearestAnchorName(player.getX(), player.getY());
								final java.util.List<String> route = _geoRouter.route(near, bad);
								if ((route != null) && (route.size() > 2))
								{
									final com.livingworlds.botai.mind.Anchor hop = anchorByName(route.get(1));
									if (hop != null)
									{
										LOGGER.info("BotAi travel: bot=" + player.getName() + " route " + String.join("->", route));
										// teleport hops prove nothing about walkability —
										// the edge only earns its pass on a walked arrival
										_travelLegGk = true;
										player.teleToLocation(new Location(hop.x(), hop.y(), hop.z()), false);
										return;
									}
								}
								else if ((route != null) && route.isEmpty())
								{
									_geoLearned.edgeFailed(near, bad);
								}
							}
							// Wi 4.10: §9.8 A5 gatekeeper pattern — dungeons and
							// cross-map hops are unreachable on foot. Jump to the
							// anchor cell itself (a proven valid spawn spot);
							// getValidLocation(player,…) walks from the PLAYER and
							// loops (6918 jumps/10min in the first smoke). The
							// 60s cooldown breaks any residual cycle.
							_lastGkMs = now;
							_travelLegGk = true;
							final int j = ((int) (_id % 5) - 2) * 120;
							player.teleToLocation(new Location(_anchor.x() + j, _anchor.y() - j, _anchor.z()), false);
							LOGGER.info("BotAi travel: bot=" + player.getName() + " GK-jumps to " + bad + " (" + (long) dist + " units, no foot path)");
							return;
						}
						else if (BotAiConfig.TRAVEL_GK)
						{
							return; // GK range, within cooldown: wait it out, no bench strike
						}
						else
						{
							// D5: a fresh repick needs its walk window.
						if ((now - _failRepickMs) < 5_000L)
						{
							return;
						}
						_failRepickMs = now;
						markAnchorBad(bad, now);
						benchStrike(bad);
						// D3: exclude the failed anchor — same ladder-same-spot trap.
						if (repickAnchor(player, bad))
						{
							LOGGER.info("BotAi travel: bot=" + player.getName() + " cannot path to " + bad + ", re-picked " + _anchor.name());
						}
						else
						{
							// No alternative for this level band: farm where
							// we stand instead of grinding the wall forever.
							LOGGER.info("BotAi travel: bot=" + player.getName() + " cannot path to " + bad + " and no alternative — farming in place");
							farmNearestMonster(player);
						}
						}
					}
					else
					{
						player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, dest));
					}
				}
				return;
			}
			farmNearestMonster(player);
		}

		/** Wi 4.10 GeoHealer NUDGE; Wi 5.6 s2: a real micro-displacement first —
		 * repicking the goal leaves a physically wedged bot in its pocket. */
		private void geoNudge()
		{
			final Player player = hotBots().get(_id);
			if ((player == null) || player.isDead() || player.isInCombat())
			{
				return;
			}
			_stuckStrikes = 0;
			_lastTravelPos = null;
			if (geoMicroEscape(player))
			{
				return; // freed by displacement; the MOVE_TO loop retries the same anchor
			}
			// D3: never re-pick the anchor we are being nudged off.
			if (!repickAnchor(player, _anchor != null ? _anchor.name() : null))
			{
				farmNearestMonster(player);
			}
			LOGGER.info("BotAi geo: nudge bot=" + player.getName());
		}

		/** Wi 5.6 s2: learned escape vector first, then 8 compass candidates in
		 * non-blacklisted cells; getValidLocation validates Z. The >100-unit
		 * guard rejects the "cell beside the player" degenerate result (the
		 * 6918-jump lesson). */
		private boolean geoMicroEscape(Player player)
		{
			if (_geoLearned == null)
			{
				return false;
			}
			final int cx = player.getX() / 512;
			final int cy = player.getY() / 512;
			final int[][] cands = new int[17][];
			int n = 0;
			final int[] learned = _geoLearned.bestEscape(cx, cy);
			if (learned != null)
			{
				cands[n++] = learned;
			}
			final int[][] dirs =
			{
				{
					1, 0
				},
				{
					-1, 0
				},
				{
					0, 1
				},
				{
					0, -1
				},
				{
					1, 1
				},
				{
					1, -1
				},
				{
					-1, 1
				},
				{
					-1, -1
				}
			};
			for (int k = 0; (k < 2) && (n < cands.length); k++)
			{
				final int len = (k == 0) ? 256 : 512;
				for (int[] d : dirs)
				{
					if (n >= cands.length)
					{
						break;
					}
					cands[n++] = new int[]
					{
						d[0] * len, d[1] * len
					};
				}
			}
			for (int i = 0; i < n; i++)
			{
				final int dx = cands[i][0];
				final int dy = cands[i][1];
				final int tx = player.getX() + dx;
				final int ty = player.getY() + dy;
				if (_geoLearned.stuckBlocked(tx / 512, ty / 512, System.currentTimeMillis(), BotAiConfig.GEO_STUCK_TTL_MIN * 60_000L))
				{
					continue; // known wedge — do not jump out of one tree into the next
				}
				final Location valid = GeoEngine.getInstance().getValidLocation(player, new Location(tx, ty, player.getZ()));
				if ((valid != null) && (Math.abs(valid.getX() - player.getX()) + Math.abs(valid.getY() - player.getY()) > 100))
				{
					_lastEscX = player.getX();
					_lastEscY = player.getY();
					player.teleToLocation(valid, false);
					_lastEscVec = new int[]
					{
						cx, cy, dx, dy
					};
					_lastEscAt = System.currentTimeMillis();
					LOGGER.info("BotAi geo: escape bot=" + player.getName() + " cell=" + cx + "|" + cy + " vec=" + dx + "," + dy + ((i == 0) && (learned != null) ? " (learned)" : ""));
					return true;
				}
			}
			return false;
		}

		/** N deaths at one anchor in the window (whoever dealt them) — migrate. */
		private void onMyDeath(Player player)
		{
			if (_anchor == null)
			{
				return;
			}
			// M16 (Belelin, 14:01:37): deaths taken while the party hunts are
			// war casualties, not victim camping — don't accumulate strikes
			// and don't drag the bot off the boss to a farm anchor.
			if (huntMarchActive(player))
			{
				return;
			}
			if (_victimCamp.strike(_anchor.name(), System.currentTimeMillis()))
			{
				markAnchorBad(_anchor.name(), System.currentTimeMillis());
				LOGGER.info("BotAi anti-camp: bot=" + player.getName() + " migrates off " + _anchor.name() + " (" + BotAiConfig.PVP_VICTIM_MIGRATE_DEATHS + " deaths in " + BotAiConfig.PVP_VICTIM_CAMP_WINDOW_MIN + "min)");
				// D3: migrate AWAY, not to the nearest (same) anchor.
				repickAnchor(player, _anchor.name());
			}
		}

		/** Wi 4.10 GeoHealer TELEPORT_SAFE: jump to a valid cell near the anchor. */
		private void geoTeleport()
		{
			final Player player = hotBots().get(_id);
			if ((player == null) || player.isDead())
			{
				return;
			}
			final Location dest = _anchor == null ? new Location(player.getX(), player.getY(), player.getZ()) : new Location(_anchor.x(), _anchor.y(), _anchor.z());
			Location valid = GeoEngine.getInstance().getValidLocation(player, dest);
			if ((valid != null) && (_geoLearned != null) && _geoLearned.stuckBlocked(valid.getX() / 512, valid.getY() / 512, System.currentTimeMillis(), BotAiConfig.GEO_STUCK_TTL_MIN * 60_000L))
			{
				valid = dest; // resolved into a known wedge — the anchor's own cell beats it
			}
			player.teleToLocation(valid, false);
			_stuckStrikes = 0;
			_lastTravelPos = null;
			LOGGER.info("BotAi geo: teleported bot=" + player.getName() + " from " + player.getX() + "," + player.getY() + " to a valid cell " + valid.getX() + "," + valid.getY());
		}

		/** Wi 4.10 GeoHealer DEMOTE: hand the hopeless bot back to the engine's cold side. */
		private void geoDemote()
		{
			final Player player = hotBots().get(_id);
			if (player == null)
			{
				return;
			}
			// M19b: a bot on a live hunt is pinned engine-hot for the march —
			// the demoter here silently un-pinned marchers mid-journey
			// (Joraeltha, demoted 6.4k from Queen Ant).
			if (huntMarchActive(player))
			{
				return;
			}
			_geoAdapters.remove((int) _id);
			LOGGER.info("BotAi geo: demote bot=" + player.getName() + " to cold");
			org.l2jmobius.gameserver.livingpop.LivingPopulationManager.getInstance().setBotHot(player.getName(), false, msg -> LOGGER.warning("BotAi geo: " + msg));
		}

		private boolean repickAnchor(Player player)
		{
			return repickAnchor(player, null, true);
		}

		/** Owner 2026-12-18: eviction passes the benched anchor so the relaxation
		 * ladder can never hand the same spot back (evict -> re-pick -> evict loop). */
		private boolean repickAnchor(Player player, String exclude)
		{
			return repickAnchor(player, exclude, true);
		}

		/**
		 * Owner 2026-12-18: strict mode (allowBenched=false) never relaxes into
		 * benched anchors — eviction with both agony spots benched flipped the
		 * bot between them every 60s and stalled a 35-minute raid march. When
		 * nothing unbenched exists the bot simply stays until a bench expires.
		 */
		private boolean repickAnchor(Player player, String exclude, boolean allowBenched)
		{
			// D5 (Ashel ping-pong): personal bans hold their 60s TTL through
			// every rung — the old ladder cleared them after one pass and a
			// two-anchor bot flipped A<->B every 2s. When everything viable is
			// personally banned, return false: the caller farms in place until
			// the TTLs expire instead of grinding the wall forever.
			final long nowMs = System.currentTimeMillis();
			final java.util.List<com.livingworlds.botai.mind.Anchor> pool = new java.util.ArrayList<>();
			final int level = player.getLevel();
			for (com.livingworlds.botai.mind.Anchor a : _anchors)
			{
				if ((level < a.minLevel()) || (level > a.maxLevel()) || anchorBad(a.name(), nowMs) || isBenched(a.name()) || a.name().equals(exclude))
				{
					continue;
				}
				pool.add(a);
			}
			if (allowBenched && pool.isEmpty())
			{
				// Global bench next: contesting a busy anchor still beats farming
				// nothing — but never one this bot personally failed on.
				for (com.livingworlds.botai.mind.Anchor a : _anchors)
				{
					if ((level >= a.minLevel()) && (level <= a.maxLevel()) && !anchorBad(a.name(), nowMs) && !a.name().equals(exclude))
					{
						pool.add(a);
					}
				}
			}
			if (allowBenched && pool.isEmpty())
			{
				for (com.livingworlds.botai.mind.Anchor a : _anchors)
				{
					if (!anchorBad(a.name(), nowMs) && !a.name().equals(exclude))
					{
						pool.add(a); // any other anchor at all beats standing forever
					}
				}
			}
			if (pool.isEmpty())
			{
				return false;
			}
			_anchor = com.livingworlds.botai.mind.SpotPicker.pick(pool, level, java.util.Map.of(), player.getX(), player.getY(), player.getZ());
			return true;
		}

		/** Wi 2.7: nearest-anchor tracking, throttled to once a second; feeds the registry on transitions. */
		private void updatePresence(Player player)
		{
			if ((_presence == null) || _anchors.isEmpty())
			{
				return;
			}
			final long now = System.currentTimeMillis();
			if ((now - _lastAnchorCheckMs) < 1000L)
			{
				return;
			}
			_lastAnchorCheckMs = now;
			com.livingworlds.botai.mind.Anchor nearest = null;
			int bestDist = Integer.MAX_VALUE;
			for (com.livingworlds.botai.mind.Anchor a : _anchors)
			{
				final long dx = player.getX() - a.x();
				final long dy = player.getY() - a.y();
				final int d = (int) Math.sqrt((dx * dx) + (dy * dy));
				if (d < bestDist)
				{
					bestDist = d;
					nearest = a;
				}
			}
			// Anchors are zone-polygon CENTROIDS; this build's zones span up to
			// ~5k units, so the on-anchor gate is the wider of the configured
			// radius or the polygon reality (evidence: bots materialized inside
			// zones yet >3000 from the centroid, presence stayed empty).
			final int gate = Math.max(BotAiConfig.ZONE_RADIUS * 2, 5000);
			final String at = (nearest != null) && (bestDist <= gate) ? nearest.name() : null;
			if (java.util.Objects.equals(at, _presenceAnchor))
			{
				if (at != null)
				{
					_presence.onHeartbeat(partyKeyOf(player, _id), at, now);
					// Wi 4.1 (§9.1): standing on an anchor holds/contests its claim.
					touchClaim(player, at, now);
					contestTick(player, at, now);
				}
				return;
			}
			final long pk = partyKeyOf(player, _id);
			if (_presenceAnchor != null)
			{
				_presence.onZoneLeave(pk, _presenceAnchor, now);
				_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.ZONE_LEAVE, _id, 0, 0, _presenceAnchor));
			}
			_presenceAnchor = at;
			if (at != null)
			{
				_presence.onZoneEnter(pk, at, 0, now);
				_events.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.ZONE_ENTER, _id, 0, 0, at));
				LOGGER.info("BotAi zone: bot=" + player.getName() + " anchor=" + at + " dist=" + bestDist);
			}
		}

		private boolean pkHuntActive()
		{
			return System.currentTimeMillis() < _pkPatrolUntilMs;
		}

		/** Wi 4.1 (§9.1): farming party refreshes its claim on the anchor. */
		private void touchClaim(Player player, String anchorKey, long now)
		{
			if (_claims == null)
			{
				return;
			}
			final Party party = player.getParty();
			_claims.touch(anchorKey, partyKeyOf(player, _id), player.getLevel(), party != null ? party.getMemberCount() : 1, now);
		}

		/**
		 * Wi 4.1 (§9.1): a stranger party on a claimed anchor contests it —
		 * ultimatum once per cooldown pair, then utility decides fight/withdraw.
		 * Runs only while not already engaged.
		 */
		private void contestTick(Player player, String anchorKey, long now)
		{
			if ((_claims == null) || (_presence == null) || (_intendedTargetId != 0) || (now < _nextContestCheckMs))
			{
				return;
			}
			_nextContestCheckMs = now + 5000L;
			final var claim = _claims.claimOf(anchorKey, now);
			if (claim == null)
			{
				return;
			}
			final long myParty = partyKeyOf(player, _id);
			if (claim.partyKey() == myParty)
			{
				return; // we hold this anchor
			}
			// M6: a party marching on a boss doesn't demand farm anchors —
			// the contest dragged hunting parties into 4-minute spot wars.
			if (huntMarchActive(player))
			{
				return;
			}
			final int partiesHere = _presence.snapshot(now).occupancyByParty().getOrDefault(anchorKey, 0);
			final int strangers = Math.max(0, partiesHere - 1); // owner excluded, challenger (we) included
			if (!_claims.shouldContest(anchorKey, claim.partyKey(), strangers, now))
			{
				return;
			}
			if (!_claims.openUltimatum(anchorKey, claim.partyKey(), myParty, now))
			{
				return;
			}
			final Party mine = player.getParty();
			final int mySize = mine != null ? mine.getMemberCount() : 1;
			final double strengthRatio = (double) (player.getLevel() * mySize) / (double) Math.max(1, claim.level() * claim.size());
			final double aggression = _profile == null ? 0.5 : _profile.aggression();
			final double discipline = _profile == null ? 0.5 : _profile.discipline();
			final int grudgeHeat = _grudges == null ? 0 : _grudges.openSeverityFor(player.getObjectId(), (int) claim.partyKey());
			final var decision = com.livingworlds.botai.social.ContestUtility.decide(strengthRatio, aggression, discipline, grudgeHeat);
			LOGGER.info("BotAi ultimatum: bot=" + player.getName() + " (id=" + _id + ", party=" + myParty + ") demands " + anchorKey + " from party=" + claim.partyKey() + " (" + decision + ", ratio=" + String.format("%.2f", strengthRatio) + ")");
			for (Player b : hotBots().values())
			{
				final long bp = partyKeyOf(b, botIdOf(b));
				if ((bp == claim.partyKey()) || (bp == myParty))
				{
					b.sendMessage("[Спот] " + anchorKey + ": освободите территорию!");
				}
			}
			if (decision == com.livingworlds.botai.social.ContestUtility.Decision.FIGHT)
			{
				_contestPartyKey = claim.partyKey();
				_contestUntilMs = now + (BotAiConfig.SPOT_ULTIMATUM_SEC + 60) * 1000L;
			}
			else
			{
				// §9.1: withdraw — farm a different anchor.
				markAnchorBad(anchorKey, System.currentTimeMillis());
				// Owner 2026-12-18: every weak withdrawal strikes the anchor globally —
				// repeated ones bench it for everyone for a while, diverting the stream.
				com.livingworlds.botai.social.ContestPunish.withdrawStrike(anchorKey, now);
				// Chronic withdrawer: personal counter survives the global strike
				// window (Moris demanded every ~10 min forever, ratio 0.61 — never
				// punished, never benched). N strikes -> migrate away for good.
				if (anchorKey.equals(_withdrawAnchor))
				{
					_withdrawCount++;
				}
				else
				{
					_withdrawAnchor = anchorKey;
					_withdrawCount = 1;
				}
				if (_withdrawCount >= BotAiConfig.CONTEST_WITHDRAW_MIGRATE)
				{
					_withdrawCount = 0;
					LOGGER.info("BotAi travel: bot=" + player.getName() + " is a chronic withdrawer of " + anchorKey + " — migrating");
				}
				// M28b: position forensics — Fenormir read 266624 units to a Cruma
				// anchor right after a withdraw repick; the corruption source is
				// invisible without knowing where the bot stood at the divert.
				LOGGER.info("BotAi withdraw-divert: bot=" + player.getName() + " at=" + player.getX() + "," + player.getY() + "," + player.getZ() + " leaves " + anchorKey + " (ratio=" + String.format("%.2f", strengthRatio) + ")");
				repickAnchor(player);
				// Owner 2026-12-18: the holder may answer a weak demand with a punitive PK hunt.
				if (com.livingworlds.botai.social.ContestPunish.shouldPunish(strengthRatio, Math::random))
				{
					com.livingworlds.botai.social.ContestPunish.hunt(claim.partyKey(), _id, now);
					// Owner 2026-12-18: the hunt is a location purge — the holder
					// party clears the whole anchor of foreign players.
					com.livingworlds.botai.social.ContestPunish.huntLocation(claim.partyKey(), anchorKey, now);
					LOGGER.info("BotAi punish: holder party=" + claim.partyKey() + " opens a purge hunt on " + anchorKey + " — first target bot=" + player.getName() + " (id=" + _id + ", ratio=" + String.format("%.2f", strengthRatio) + ")");
				}
			}
		}

		private int anchorDistance(Player player)
		{
			if (_anchor == null)
			{
				return 0;
			}
			final long dx = player.getX() - _anchor.x();
			final long dy = player.getY() - _anchor.y();
			return (int) Math.sqrt((dx * dx) + (dy * dy));
		}

		private void farmNearestMonster(Player player)
		{
			if (player.isAttackingNow() || (player.getTarget() instanceof org.l2jmobius.gameserver.model.actor.instance.Monster))
			{
				return;
			}
			// Owner 2026-12-18: sticky farm target — "first visible" rescanned
			// every reeval flipped targets several times a second (goal thrash).
			if ((_farmTargetId != 0) && (_farmTarget != null))
			{
				final var m = _farmTarget.get();
				if ((m != null) && !m.isDead() && (player.calculateDistance2D(m) < 3000))
				{
					player.setTarget(m);
					player.getAI().setIntention(Intention.ATTACK, m);
					return;
				}
				_farmTargetId = 0;
				_farmTarget = null;
			}
			final var found = new org.l2jmobius.gameserver.model.actor.instance.Monster[1];
			World.getInstance().forEachVisibleObjectInRange(player, org.l2jmobius.gameserver.model.actor.instance.Monster.class, 2500, m -> {
				if (!m.isDead() && !m.isRaid() && (found[0] == null))
				{
					found[0] = m;
				}
			});
			if (found[0] != null)
			{
				_farmTargetId = found[0].getObjectId();
				_farmTarget = new java.lang.ref.WeakReference<>(found[0]);
				if (found[0].getObjectId() != _lastFarmLogId)
				{
					_lastFarmLogId = found[0].getObjectId();
					LOGGER.info("BotAi goal: bot=" + player.getName() + " farms " + found[0].getName());
				}
				player.setTarget(found[0]);
				player.getAI().setIntention(Intention.ATTACK, found[0]);
			}
		}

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
				if (target == null)
				{
					return;
				}
				if (target.isDead())
				{
					// Attribution only for victims we actually attacked (a
					// corpse we merely scanned may have died to a monster).
					if (_attackedTargetId == target.getObjectId())
					{
						// P3: victim flag state at the kill — a white victim means
						// the killer went PK/red and the §8.6 karma gate engages.
						{
						final Party kp = player.getParty();
						final Party vp = target.getParty();
						LOGGER.info("BotAi kill: bot=" + player.getName() + " (id=" + _id + ", party=" + ((kp != null) && (kp.getLeader() != null) ? kp.getLeader().getObjectId() : 0) + ", at=" + player.getX() + "," + player.getY() + ") slew player=" + target.getName() + " (objectId=" + target.getObjectId() + ", party=" + ((vp != null) && (vp.getLeader() != null) ? vp.getLeader().getObjectId() : 0) + ", at=" + target.getX() + "," + target.getY() + ", victimFlag=" + target.getPvpFlag() + ", victimKarma=" + target.getKarma() + ", killerKarma=" + player.getKarma() + ")");
						// M34: a slain victim closes every punitive hunt on it.
						com.livingworlds.botai.social.ContestPunish.onKill(target.getObjectId());
						// M35: a murderer's kill while rampaging counts as a claim
						// (the ascent itself is karma-driven, see the tick poll).
						if (_murderer)
						{
							_murderKills++;
							final long[] episode = _murderEpisode.get(Long.valueOf(_id));
							if (episode != null)
							{
								episode[1]++; // M41: a claim re-arms the rampage (lapse lifts next tick)
							}
							LOGGER.info("BotAi murderer: bot=" + player.getName() + " claims " + target.getName() + " (karma=" + player.getKarma() + ", kills=" + _murderKills + ")");
						}
					}
						// meta carries the victim's flag state for the kill
						// counters: 1 = innocent victim (a PK), 0 = flagged/karma fight
						event(com.livingworlds.botai.events.BotEventType.KILL, target.getObjectId(), (target.getPvpFlag() == 0 && target.getKarma() <= 0) ? 1 : 0);
						// M38: this kill IS the incident the director must see.
						recordKillForKpi(_anchor == null ? "field" : _anchor.name());
						// Wi 3.4: write the grudge HERE — the FSM DEATH events
						// carry targetId=0 and GrudgeService rightly drops them,
						// so the runtime pipeline never recorded anything.
						final boolean vendetta = BotAiConfig.FACTION_AXIS_ENABLED
							&& com.livingworlds.botai.social.FactionAxis.inFactionZone(_anchor == null ? "" : _anchor.name())
							&& com.livingworlds.botai.social.FactionAxis.hostile(com.livingworlds.botai.social.FactionAxis.of(standClanOf(_id)), com.livingworlds.botai.social.FactionAxis.of(standClanOf(botIdOf(target))));
						if (_grudges != null)
						{
							final Party mine = player.getParty();
							_grudges.onBotDeath((int) botIdOf(target), player.getObjectId(), false, _anchor == null ? "field" : _anchor.name(), (mine != null) && (mine.getMemberCount() > 1), player.getKarma(), vendetta ? com.livingworlds.botai.social.FactionAxis.grudgeBoost() : 0);
						economyOnKill(player, target);
						}
						// Wi 4.6 (§9.4): the vendetta also lands in war_event.
						if ((_warEvents != null) && vendetta)
						{
							_warEvents.record("SKIRMISH", null, standClanOf(_id) > 0 ? standClanOf(_id) : null, standClanOf(botIdOf(target)) > 0 ? standClanOf(botIdOf(target)) : null, standClanOf(_id) > 0 ? standClanOf(_id) : null, 2, _anchor == null ? "field" : _anchor.name(), "faction");
						}
						// Wi 4.4 (§9.6): a patrol kill of a white victim is PK —
						// the killer carries karma from here on (engine side).
						final MassState msK = _mass;
						if ((msK != null) && msK.active)
						{
							final int victimC = standClanOf(botIdOf(target));
							if (victimC == msK.clanA)
							{
								msK.deathsA++;
							}
							else if (victimC == msK.clanB)
							{
								msK.deathsB++;
							}
						}
						if ((_warEvents != null) && pkHuntActive() && (target.getPvpFlag() == 0) && (target.getKarma() == 0))
						{
							final Party minePK = player.getParty();
							_warEvents.record("PK", null, player.getClanId() > 0 ? player.getClanId() : null, target.getClanId() > 0 ? target.getClanId() : null, null, (minePK != null ? minePK.getMemberCount() : 1) + 1, _pkPatrolAnchor == null ? "field" : _pkPatrolAnchor, "pk-patrol by " + String.valueOf(partyLeaderOf(partyKeyOf(player, _id))));
						}
						// Wi 4.1 (§9.1): a kill inside an honored ultimatum is a
						// spot contest outcome — war_event row, winner = killer side.
						if ((_warEvents != null) && (_contestPartyKey != 0) && (partyKeyOf(target, botIdOf(target)) == _contestPartyKey))
						{
							final Party mineK = player.getParty();
							final int participants = (mineK != null ? mineK.getMemberCount() : 1) + 2;
							_warEvents.record("SPOT_CONTEST", null, player.getClanId() > 0 ? player.getClanId() : null, target.getClanId() > 0 ? target.getClanId() : null, player.getClanId() > 0 ? player.getClanId() : null, participants, _anchor == null ? "field" : _anchor.name(), "contest-kill by " + String.valueOf(partyLeaderOf(partyKeyOf(player, _id))));
						}
					}
					_fightStartMs = 0;
					_intendedTargetId = 0;
					_attackedTargetId = 0;
					return;
				}
				final long now = System.currentTimeMillis();
				final Long cd = _pairCooldownUntil.get(target.getObjectId());
				if ((cd != null) && (now < cd))
				{
					_intendedTargetId = 0;
					_attackedTargetId = 0;
					return;
				}
				// P1: unresolved-fight watchdog — two potion-stocked bots can
				// trade heals forever; disengage and cool the pair off.
				if (_fightStartMs == 0)
				{
					_fightStartMs = now;
				}
				else if ((now - _fightStartMs) > BotAiConfig.FIGHT_MAX_MS)
				{
					_pairCooldownUntil.put(Long.valueOf(target.getObjectId()), Long.valueOf(now + BotAiConfig.PAIR_COOLDOWN_MS));
					LOGGER.info("BotAi disengage: bot=" + player.getName() + " (id=" + _id + ") vs " + target.getName() + " after " + ((now - _fightStartMs) / 1000) + "s (stalemate), cooldown " + (BotAiConfig.PAIR_COOLDOWN_MS / 60000) + "min");
					_fightStartMs = 0;
					_intendedTargetId = 0;
					_attackedTargetId = 0;
					player.getAI().setIntention(Intention.ACTIVE);
					player.setTarget(null);
					repickAnchor(player);
					return;
				}
				if (target.isSpawned())
				{
					// Engine paths pair setTarget with setIntention (see
					// LivingPartyTravel.defend): ATTACK without a target set
					// is not acted on. Log once per victim switch.
					if (_attackedTargetId != target.getObjectId())
					{
						_attackedTargetId = target.getObjectId();
						_fightStartMs = now;
						{
					final Party ap = player.getParty();
					final Party tpk = target.getParty();
					LOGGER.info("BotAi attack: bot=" + player.getName() + " (id=" + _id + ", party=" + ((ap != null) && (ap.getLeader() != null) ? ap.getLeader().getObjectId() : 0) + ", at=" + player.getX() + "," + player.getY() + ") -> player=" + target.getName() + " (objectId=" + target.getObjectId() + ", party=" + ((tpk != null) && (tpk.getLeader() != null) ? tpk.getLeader().getObjectId() : 0) + ", at=" + target.getX() + "," + target.getY() + ", best=" + (_bestTarget == null ? "?" : _bestTarget.hostility()) + ")");
				}
					}
					player.setTarget(target);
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
