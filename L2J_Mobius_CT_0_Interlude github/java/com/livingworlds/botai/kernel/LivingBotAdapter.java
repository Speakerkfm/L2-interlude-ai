package com.livingworlds.botai.kernel;

import com.livingworlds.botai.director.Hunt;
import com.livingworlds.botai.director.MassState;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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
import com.livingworlds.botai.persistence.BotProfile;
import static com.livingworlds.botai.kernel.BotAiBootstrap.*;

/** BotHandle over a hot living bot. Wi 1.2 replaces the tick body. */
final class LivingBotAdapter implements BotHandle
{
	private final long _id;

	/** R3: the boss-march watchdog (mind) - progress, stalls, GK cadence, full legs. */
	private final com.livingworlds.botai.mind.HuntMarch _march = new com.livingworlds.botai.mind.HuntMarch();
	/** R3: the anchor-travel safety state machine (mind) - stuck strikes, repick window, storms, escape credit. */
	private final com.livingworlds.botai.mind.AnchorTravel _travel = new com.livingworlds.botai.mind.AnchorTravel();
	/** Wi 2.1: deterministic personality; consumed by Wi 2.2 thresholds. */
	private BotProfile _profile;
	/** Wi 2.6: current §4.4 goal and the farm anchor picked for the level. */
	private com.livingworlds.botai.mind.Goal _goal = com.livingworlds.botai.mind.Goal.FARM_SPOT;
	/** M39: gauge bookkeeping for the FSM-state and goal histograms. */
	/** M40: rising-edge memory for the retreat-episode counter. */
	/** M42: last ambush minute already counted (episode semantics). */
	private long _ambushWindowLast = -1L;
	/** M42: cached ambush inputs — set with the profile, pays for the
	 * episode gate's branches in the complexity ratchet. */
	private double _ambushAggression = 0.5;
	private double _ambushRisk = 0.5;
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
	/** D5 (Ashel ping-pong): personal anchor bans carry a 60s TTL — the old
	 * Set was cleared by the relaxation ladder after one pass, so a bot with
	 * two viable anchors flipped A<->B every 2s (104 fail-repicks / 3 min). */
	private final java.util.Map<String, Long> _badAnchorsUntil = new java.util.concurrent.ConcurrentHashMap<>();
	/** D5: fail-repick cooldown — a fresh repick gets its walk window. */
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
	/** M35 (owner request): karma after a PK makes a murderer — the only
	 * goal is clearing the location of foreign players; nothing overrides
	 * it and only the murderer's own death ends it (karma -> 0). */
	private boolean _murderer;
	/** M41: rampage lapsed — the killer farms while red instead of chasing. */
	private boolean _murderLapsed;
	private long _murderAscendMs;
	private int _murderKills;
	/** M10: hunt-travel watchdog — check cadence, last pos, stall strikes, GK cooldown. */
	/** M21: hunt cell the engine's full-leg MOVE_TO was last issued for. */
	/** M22a: when the full-leg intention was last issued (throttle). */
	/** M25: best (smallest) distance-to-boss seen for the current hunt and
	 * when it was last improved — the orbit detector's memory. */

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
	/** M49: target id whose press episode is already logged (episode, never per-tick). */
	private int _pressLoggedId;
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
			// profileOf is load-or-seed, never null (ProfileService contract)
			_ambushAggression = _profile.aggression();
			_ambushRisk = _profile.riskTolerance();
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
			releaseGauges(); // M42: the null-detach leaked the histograms — cold churn
			// (keep-warm re-hot, geo bench) grew the state/goal sums to 2x the
			// live population and climbing; verified on the 18:46 refactored boot.
			return;
		}
		if (BotAiConfig.SELF_TEST || !player.isOnline())
		{
			releaseGauges(); // M39: a detached bot must not haunt the histograms
			return; // selftest owns the FSM evidence; Wi 1.1 proved scheduling alone
		}
		final long now = System.currentTimeMillis();
		pollMurdererAscend(player, now);
		pollMurdererLapse(now);
		if (now - _l1LastMs >= BotAiConfig.L1_PERIOD_MS)
		{
			_l1LastMs = now;
			_l1Tick++;
			rescanTarget(player); // L1 (Wi 1.3) + focus protocol (Wi 1.4)
		}
		final L0CombatFsm.Transition t = _l0.step(_id, buildStimulus(player));
		if (t.state() != _lastState)
		{
			onStateChange(player, t);
		}
		retreatSafePoint(player, t);
		_lastState = t.state();
		// Wi 2.6: the L2 goal drive — peace-time movement. Without a live
		// hostile the FSM idles, and idle hot bots stand at their
		// materialization spots ("Stuck?" findings, Wi 2.5).
		driveGoal(player, t);
		execute(player, t);
	}

	/** M35b: the engine's own PK verdict is karma > 0 — poll it instead
	 * of sampling at kill-scan time (a victim that fought back flips
	 * print-time flags; Dûnumir read 2 white-looking kills, 1 PK). */
	private void pollMurdererAscend(Player player, long now)
	{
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
	}

	/** M41 circuit breaker: a rampage that has claimed nothing for
	 * MURDERER_LAPSE_MIN is a ghost chase, not a purge — the killer
	 * lapses into hermitry (normal rotation while red; KarmaPolicy
	 * keeps him out of towns). A claim re-arms the rampage instantly. */
	private void pollMurdererLapse(long now)
	{
		if (_murderer)
		{
			final long[] episode = _murderEpisode.get(Long.valueOf(_id));
			_murderLapsed = (episode != null) && (episode[1] == 0L) && ((now - episode[0]) >= BotAiConfig.MURDERER_LAPSE_MIN * 60_000L);
		}
		else
		{
			_murderLapsed = false;
		}
	}

	private void onStateChange(Player player, L0CombatFsm.Transition t)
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

	/** §12.3: pick the safe point once per retreat, keep it until arrival. */
	private void retreatSafePoint(Player player, L0CombatFsm.Transition t)
	{
		if ((t.state() == CombatState.RETREAT) && (_safePoint == null))
		{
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
			candidates.add(candidateOf(player, p, leaderTargetId));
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

	/** One visible player -> one scored candidate with its hostility verdict. */
	private TargetFacts candidateOf(Player player, Player p, long leaderTargetId)
	{
		final boolean contested = (_contestPartyKey != 0) && (System.currentTimeMillis() < _contestUntilMs) && (partyKeyOf(p, botIdOf(p)) == _contestPartyKey);
		HostilityReason reason = marchProtected(player, p, hostilityOf(player, p, contested));
		if (reason == HostilityReason.NONE)
		{
			reason = escalateNone(player, p);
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
		return new TargetFacts(p.getObjectId(), p.getLevel(), gearTierOf(p), classWeightOf(p), (int) player.calculateDistance2D(p), pct(p.getCurrentHp(), p.getMaxHp()), reason, false, p.getObjectId() == leaderTargetId, false);
	}

	/** M7 (tightens M6): on a hunt march ONLY self-defense engages.
	 * Suppressing just AMBUSH/SPOT_CONTEST left grudge/war chains
	 * re-freezing the march at crowd density — Orindil acquired a
	 * fresh pursuit target every ~30s and crawled 4 u/s at 15k
	 * from the boss. Anyone already aiming at us stays a target.
	 * M15 (Torgar gank 13:13:23): opportunistic picks also stay off
	 * the MEMBERS of a party currently fighting its boss — a 3-man
	 * ambush slew the hunt leader two minutes into the Karuta
	 * fight and the hunt dissolved without ever wiping. Meaningful
	 * reasons (grudge/war) still apply.
	 * M20: the whole MARCH is protected, not just the engaged tick —
	 * the Queen Ant approach corridor (ant-nest zerg) ambushed
	 * marchers at ~7k out until the crawl died (Joraeltha). */
	private HostilityReason marchProtected(Player player, Player p, HostilityReason reason)
	{
		if ((reason != HostilityReason.NONE) && (p.getTarget() != player) && huntMarchActive(player))
		{
			return HostilityReason.NONE;
		}
		if (((reason == HostilityReason.AMBUSH) || (reason == HostilityReason.SPOT_CONTEST) || (reason == HostilityReason.PK_HUNT)) && (huntMarchActive(p) || _rbLedger.engaged(partyKeyOf(p, botIdOf(p)))))
		{
			return HostilityReason.NONE;
		}
		return reason;
	}

	/** The §4.3 escalations for a player the base verdict cleared. Later
	 * writers win, exactly as the old inline chain did (a mass war
	 * overrides a faction verdict, a punitive hunt overrides both). */
	private HostilityReason escalateNone(Player player, Player p)
	{
		HostilityReason reason = HostilityReason.NONE;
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
		return reason;
	}

	/** Wi 2.5 (§9.7): the spontaneous-skirmish coin; logs + publishes once per trigger. */
	private HostilityReason ambushIfRolled(Player self, Player other)
	{
		final int myLevel = self.getLevel();
		final int theirLevel = other.getLevel();
		// Same attention radius = same band in practice; ±1 tier gate:
		final int tierGap = Math.abs((myLevel / 20) - (theirLevel / 20));
		final double aggression = _ambushAggression;
		final double risk = _ambushRisk;
		final Party mine = self.getParty();
		final int advantage = (mine != null ? mine.getMemberCount() : 1) - 1; // unknown enemy size: assume parity
		final int grudge = _grudges == null ? 0 : _grudges.openSeverityFor(self.getObjectId(), other.getObjectId());
		final long window = System.currentTimeMillis() / 60_000L;
		// M42: count EPISODES (first roll of a bot-minute), not per-tick
		// evaluations — the funnel gauge read 2.3M "fires" in 20 minutes when
		// the real AMBUSH_STARTED count was 4.5k (same lesson as ASCENDS M41).
		final boolean newWindow = window != _ambushWindowLast;
		if (newWindow)
		{
			_ambushWindowLast = window;
			_ambushRolls.incrementAndGet();
		}
		if (com.livingworlds.botai.mind.AmbushRoll.triggers(aggression, advantage, risk, grudge, myLevel, theirLevel, tierGap, window + (_id & 0xFFFF)))
		{
			// 48h-soak follow-up: publishing the classification itself
			// flooded the journal at newbie-farm density (88% of lines —
			// pair-unique-per-window still explodes when 500 bots share a
			// few zones). The journal gets the ambush only when it converts
			// into a pursuit (see PURSUE_START below); the classification
			// stays what it is — a scoring input.
			if (newWindow)
			{
				_ambushFired.incrementAndGet();
			}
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
		if (chainBudgetTick(player, nowMs))
		{
			return;
		}
		if (visible)
		{
			noteSighting(player, nowMs);
			return;
		}
		final long elapsed = (_lastSeenAtMs == 0) ? Long.MAX_VALUE : (System.currentTimeMillis() - _lastSeenAtMs);
		final int pursuitCap = com.livingworlds.botai.mind.TraitTuning.pursuitMaxSec(_profile);
		final Pursuit.Verdict v = pursuitVerdict(elapsed, pursuitCap);
		if ((v == Pursuit.Verdict.CONTINUE) && (_lastSeenPos != null))
		{
			chaseArm(player);
		}
		else if (_pursuing)
		{
			chaseBreak(player, pursuitCap);
		}
	}

	/** M30/M32: a flickering target refreshes the sighting clock forever —
	 * budget the whole chain and force the break-off path (with its
	 * M28 cooldown) when it runs out. M32 closes the escape found by the
	 * 25-bot slice (Ithis: 155 pursue lines, zero caps): focus ticks that
	 * clear the intended id must not restart the chain, and a one-tick
	 * glimpse must not reset it either — the chain only ends when the bot
	 * is fully disengaged (no id AND no pursuit latch) or the cap fires.
	 * True = the chain cap fired, the tick is done. */
	private boolean chainBudgetTick(Player player, long nowMs)
	{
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
				_pressLoggedId = 0;
				_pursuitChainTargetId = 0L;
				return true;
			}
		}
		else
		{
			_pursuitChainTargetId = 0L;
		}
		return false;
	}

	private void noteSighting(Player player, long nowMs)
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
	}

	/** M35: a fleeing victim does not tire the murderer out — caps and
	 * break-offs are for mortals. M41: tireless is not endless — one
	 * chase may run MURDERER_PURSUIT_MAX_SEC, then the rampage
	 * switches victims instead of ghost-chasing a runner forever;
	 * a lapsed hermit is a mortal with normal caps and cooldowns. */
	private Pursuit.Verdict pursuitVerdict(long elapsed, int pursuitCap)
	{
		if (_murderer && !_murderLapsed)
		{
			return ((_lastSeenAtMs > 0) && (elapsed > BotAiConfig.MURDERER_PURSUIT_MAX_SEC * 1000L)) ? Pursuit.Verdict.BREAK : Pursuit.Verdict.CONTINUE;
		}
		return Pursuit.decide(false, _pursuing || (_lastSeenAtMs > 0), elapsed, pursuitCap);
	}

	private void chaseArm(Player player)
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

	private void chaseBreak(Player player, int pursuitCap)
	{
		_pursuing = false;
		_pursuitLogged = false;
		_pursuitCooldownUntilMs = System.currentTimeMillis() + BotAiConfig.PURSUIT_COOLDOWN_MS;
		LOGGER.info("BotAi pursue: bot=" + player.getName() + " target=" + _intendedTargetId + " broke off (pursuitMaxSec=" + pursuitCap + ", cooldown " + (BotAiConfig.PURSUIT_COOLDOWN_MS / 1000) + "s)");
		event(com.livingworlds.botai.events.BotEventType.PURSUE_BREAK, _intendedTargetId);
	}

	private void applyFocusProtocol(Player player, TargetFacts ownBest)
	{
		_focusAdopted = false;
		// M28: during the post-break cooldown the bot acquires no new
		// hostile — the goal layer finally gets a turn (farming, travel).
		if (acquisitionAllowed(ownBest))
		{
			counterInc(_hostPicked, ownBest.hostility()); // M39: what actually drives PvP
		}
		_intendedTargetId = acquisitionAllowed(ownBest) ? ownBest.targetId() : 0;
		final long partyKey = partyKeyOf(player, _id);
		if (partyKey == 0)
		{
			return; // party-less bots have no one to obey
		}
		adoptFocusCall(player, partyKey, ownBest);
		overkillGuard(partyKey, ownBest);
	}

	/** M28/murderer gate: the rampage ignores the cooldown; mortals obey it. */
	private boolean acquisitionAllowed(TargetFacts ownBest)
	{
		return (ownBest != null) && ((_murderer && !_murderLapsed) || (System.currentTimeMillis() >= _pursuitCooldownUntilMs));
	}

	private void adoptFocusCall(Player player, long partyKey, TargetFacts ownBest)
	{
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
	}

	/** §12.4 overkill: no more than OVERKILL_LIMIT attackers per target;
	 * the surplus attacker keeps its own (next-best) target instead. */
	private void overkillGuard(long partyKey, TargetFacts ownBest)
	{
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

	static long partyKeyOf(Player player, long botId)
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
		final CombatStimulus.Builder b = selfStimulus(player);
		// Hostility comes from the L1 scan above (Wi 1.3); focus from the
		// assist protocol (Wi 1.4): adoption flag or L1 leader-target match;
		// retreat + safe point from §12.3 (Wi 1.5).
		final PartyVitals v = partyVitals(player.getParty(), player);
		b.partyLowestHpPct(v.lowest()).partyAliveCount(v.alive());
		applyRetreatSignal(b, v, player.getParty());
		return b.build();
	}

	/** Distills this bot's own state into the FSM stimulus; Wi 2.4 karma verdict gates hostileNearby. */
	private CombatStimulus.Builder selfStimulus(Player player)
	{
		return CombatStimulus.builder()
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
	}

	/** The party HP fold behind the §12.3 retreat signal; a solo bot is a party of one. */
	private record PartyVitals(int members, int hpSum, int alive, int lowest, boolean leaderAlive)
	{
	}

	private PartyVitals partyVitals(Party party, Player player)
	{
		if (party == null)
		{
			final int soloHp = player.isDead() ? 0 : pct(player.getCurrentHp(), player.getMaxHp());
			return new PartyVitals(1, soloHp, player.isDead() ? 0 : 1, soloHp, true);
		}
		return foldPartyVitals(party);
	}

	private PartyVitals foldPartyVitals(Party party)
	{
		int hpSum = 0;
		int members = 0;
		int lowest = 100;
		int alive = 0;
		boolean leaderAlive = true;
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
		return new PartyVitals(members, hpSum, alive, lowest, leaderAlive);
	}

	private void applyRetreatSignal(CombatStimulus.Builder b, PartyVitals v, Party party)
	{
		if (BotAiConfig.ASSIST_SELF_TEST && (party == null) && (Math.floorMod(_id, 7) % 2 == 0))
		{
			// wounded synthetic party: forces the §12.3 HP source of the
			// retreat signal so the RETREAT -> REGROUP edge is observable
			b.retreatSignal(true);
		}
		else if (v.members() > 0)
		{
			final boolean retreat = RetreatSignal.shouldRetreat(v.hpSum() / v.members(), v.leaderAlive(), v.alive(), _lastEnemyCount);
			// M40: count retreat EPISODES by source (rising edge) — the M39
			// version ticked on every healthy party, labelling calm as
			// "outnumbered" (356k in 12 min of almost-peaceful boot).
			if (retreat && !_retreatWas)
			{
				if ((v.hpSum() / v.members()) < BotAiConfig.RETREAT_HP_PCT)
				{
					_retreatHp.incrementAndGet();
				}
				else if (!v.leaderAlive())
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
		return _rbLedger.active(partyKeyOf(player, _id)) || _rbLedger.active(player.getObjectId());
	}

	private Hunt huntFor(Player player)
	{
		// Remove under the key the hunt was FOUND under: a plain member
		// resolves the hunt by the leader's key, and removing by his own
		// objectId missed the map entry — the abandon then re-logged on
		// every tick (Lyror: 291 lines in one hour).
		long key = partyKeyOf(player, _id);
		Hunt hunt = _rbLedger.huntOf(key);
		if (hunt == null)
		{
			key = player.getObjectId();
			hunt = _rbLedger.huntOf(key);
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
				if (_rbLedger.remove(key) != null)
				{
					LOGGER.info("BotAi rb-hunt: party of " + player.getName() + " broke below raid minimum (" + members + " members) — hunt abandoned");
				}
			}
			else
			{
				migrateThinnedHunt(key, hunt);
			}
			// The shell itself stops marching (no suicide solo raids).
			return null;
		}
		return hunt;
	}

	/** M9 (eager migration): waiting for the key to die costs a
	 * full assign-scan cycle — meanwhile the splinter party
	 * thinks the hunt is gone and GK-jumps off to farm anchors
	 * (Tordoth: +75k units away from the boss in 135s). Migrate
	 * NOW to the live party that kept the core. */
	private void migrateThinnedHunt(long key, Hunt hunt)
	{
		final Long mig = com.livingworlds.botai.director.RbPlan.migrateHuntTarget(key, hunt.members(), com.livingworlds.botai.config.BotAiConfig.RB_HUNT_MIN_MEMBERS, livePartiesOf(), _rbLedger.keys());
		if ((mig != null) && _rbLedger.rekey(key, mig.longValue(), hunt))
		{
			_hfMigrated.incrementAndGet(); // M39
			// M19: the new carrier's members stay engine-hot.
			pinHuntMembers(hunt.members(), true);
			LOGGER.info("BotAi rb-hunt: party=" + key + " thinned, hunt eagerly migrated to party=" + mig + " (" + hunt.anchorKey() + ")");
		}
	}

	/** partyKey -> live member objectIds across all hot parties. */
	private static java.util.Map<Long, java.util.Set<Long>> livePartiesOf()
	{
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
		return live;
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
		if (peaceful)
		{
			evictBenched(player, now);
			goalReeval(player, now);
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
		if (hunt != null)
		{
			huntGoal(player, hunt, now);
			return;
		}
		massMuster(player, now);
		pkPatrol(player, now);
		geoArrival(player, now);
		// travel when far from the anchor; farm the nearest monster when on it
		if (anchorDistance(player) > 1500)
		{
			anchorTravel(player, now);
			return;
		}
		farmNearestMonster(player);
	}

	/** Owner 2026-12-18: a globally benched anchor disperses its crowd —
	 * standing on it forever is how the benched spot kept its queue. */
	private void evictBenched(Player player, long now)
	{
		if ((_anchor == null) || !isBenched(_anchor.name()) || (now < _evictNextMs))
		{
			return;
		}
		_evictNextMs = now + 60_000L;
		final String benchedName = _anchor.name();
		// M43/M44: evict out of the whole REGION (radius cluster + same-named
		// belt) — re-picking the next tower over, or the chain's far end,
		// kept the crowd inside cruma (92% of world kills). Strict mode keeps
		// the stay-put philosophy when nothing out-of-region fits the level.
		if (repickAnchor(player, com.livingworlds.botai.mind.AnchorCluster.leaving(_anchors, _anchor, BotAiConfig.PVP_VICTIM_CLUSTER_RADIUS), false))
		{
			LOGGER.info("BotAi travel: bot=" + player.getName() + " evicted from benched " + benchedName + ", re-picked " + _anchor.name());
		}
	}

	/** Wi 2.6 GOAP-lite re-evaluation; FARM_SPOT re-picks the anchor occupancy-aware. */
	private void goalReeval(Player player, long now)
	{
		if (!com.livingworlds.botai.mind.GoapLite.reevalDue(_goalChangedMs, now))
		{
			return;
		}
		final com.livingworlds.botai.mind.Goal next = com.livingworlds.botai.mind.GoapLite.pickGoal(new com.livingworlds.botai.mind.GoalFacts(1.0, 0, 0, 0, pct(player.getCurrentHp(), player.getMaxHp()), 0, _profile == null ? 0.5 : _profile.aggression(), (_bestTarget != null) ? 1.0 : 0.0, anchorDistance(player) / 10));
		if (next == com.livingworlds.botai.mind.Goal.FARM_SPOT)
		{
			farmAnchorReeval(player, now);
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

	/** §9.8: occupancy-aware re-choice of the farm anchor (own party excluded). */
	private void farmAnchorReeval(Player player, long now)
	{
		if (_anchors.isEmpty())
		{
			return;
		}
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

	/** Wi 4.2/4.3: EPIC_RUSH / RAID_BOSS override the goal, then march or fight. */
	private void huntGoal(Player player, Hunt hunt, long now)
	{
		final com.livingworlds.botai.mind.Goal huntGoal = hunt.epic() ? com.livingworlds.botai.mind.Goal.EPIC_RUSH : com.livingworlds.botai.mind.Goal.RAID_BOSS;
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
			huntTravel(player, hunt, rbDist, now);
			return;
		}
		huntEngaged(player, hunt, now);
	}

	/**
	 * M10 (Belaryr trio): straight-line chunked travel walks into water/cliffs
	 * and the bot stands for good (8 min at 79k). Reachability pre-check +
	 * progress watchdog (mind/HuntMarch); on a dead path GK-jump into the
	 * boss's neighbourhood (not onto its face).
	 */
	private void huntTravel(Player player, Hunt hunt, int rbDist, long now)
	{
		if (_march.watchdogDue(now))
		{
			final boolean pathable = GeoEngine.getInstance().canMoveToTarget(player, new Location(hunt.x(), hunt.y(), hunt.z()));
			if (_march.watchdog(now, rbDist, pathable, player.getX(), player.getY()) == com.livingworlds.botai.mind.HuntMarch.Verdict.GK_JUMP)
			{
				huntGkJump(player, hunt, rbDist, pathable);
				return;
			}
		}
		// M21 (Queen Ant lesson): the last 10k go to the engine's A* as ONE
		// full-leg MOVE_TO — straight 1500-chunks cut through rock and dungeon
		// crawlers died at ~7k forever.
		if (rbDist <= 10_000)
		{
			if (_march.fullLegDue(now, hunt.x(), hunt.y(), hunt.z(), player.isMoving()))
			{
				player.getAI().setIntention(Intention.MOVE_TO, new Location(hunt.x(), hunt.y(), hunt.z()));
			}
			return;
		}
		// Chunked travel: a single MOVE_TO over 20-90k units is not pathed by
		// the engine (Valakas runs stood still for 5 min); step toward the
		// target in 1500-unit waypoints.
		final double dirX = (hunt.x() - player.getX()) / (double) rbDist;
		final double dirY = (hunt.y() - player.getY()) / (double) rbDist;
		final int stepX = player.getX() + (int) (dirX * 1500);
		final int stepY = player.getY() + (int) (dirY * 1500);
		player.getAI().setIntention(Intention.MOVE_TO, new Location(stepX, stepY, hunt.z()));
	}

	/**
	 * M14 (Aelvenvyn cycle): an 1800-short landing with the boss's Z is an
	 * invalid cell for isolated bosses — the engine relocated him 26k away
	 * and the GK looped. The boss's own live cell is valid by definition; land
	 * on it with the travel-layer jitter pattern.
	 * M17 (Draais/Core bounce): an EPIC's cell sits inside an instance-zone
	 * room — the engine silently bounces the teleport and the bot re-GKs every
	 * tick. Epics land on the nearest farm anchor (tower interiors are
	 * walkable — bots farm them) and chunk-walk the remainder.
	 */
	private void huntGkJump(Player player, Hunt hunt, int rbDist, boolean pathable)
	{
		final int j = ((int) (_id % 5) - 2) * 120;
		if (hunt.epic() && (_anchors != null) && !_anchors.isEmpty())
		{
			final com.livingworlds.botai.mind.Anchor near = com.livingworlds.botai.mind.HuntMarch.nearestAnchor(_anchors, hunt.x(), hunt.y());
			if (near != null)
			{
				player.teleToLocation(new Location(near.x() + j, near.y() - j, near.z()), false);
				LOGGER.info("BotAi travel: bot=" + player.getName() + " GK-jumps near " + hunt.anchorKey() + " via " + near.name() + " (epic approach)");
				return;
			}
		}
		player.teleToLocation(new Location(hunt.x() + j, hunt.y() - j, hunt.z()), false);
		LOGGER.info("BotAi travel: bot=" + player.getName() + " GK-jumps onto " + hunt.anchorKey() + " (" + rbDist + " units, " + (pathable ? "stalled" : "no foot path") + ")");
	}

	/** At the boss: contest ultimatum, acquire the target, cast on cadence. */
	private void huntEngaged(Player player, Hunt hunt, long now)
	{
		huntContest(player, hunt, now);
		attackBoss(player, hunt);
		castAtBoss(player, hunt, now);
	}

	/** §9.2 contest: a rival hunter party at the boss — ultimatum once, then PvP via L1. */
	private void huntContest(Player player, Hunt hunt, long now)
	{
		final long myParty = partyKeyOf(player, _id);
		final long rival = rivalHuntParty(player, hunt);
		if (rival == 0)
		{
			return;
		}
		if ((_claims != null) && _claims.openUltimatum(hunt.anchorKey(), myParty, rival, now))
		{
			LOGGER.info("BotAi rb-contest: party=" + myParty + " vs party=" + rival + " at " + hunt.anchorKey() + " (" + hunt.name() + ")");
			for (Player b : hotBots().values())
			{
				final long bp = partyKeyOf(b, botIdOf(b));
				if ((bp == rival) || (bp == myParty))
				{
					b.sendMessage("[Рейд] " + hunt.name() + ": не мешайте!");
				}
			}
		}
		_contestPartyKey = rival;
		_contestUntilMs = now + 120_000L;
		// B-fix (Kelyr episode, 2026-12-18): no return — both parties race the
		// boss (as live L2 does); the contest window above arms L1, which fires
		// when it is not zerg-suppressed. The old return deadlocked two
		// suppressed parties into a silent stand-off.
	}

	/** The visible party hunting OUR boss right now (0 = none). */
	private long rivalHuntParty(Player player, Hunt hunt)
	{
		final long[] rival = new long[1];
		World.getInstance().forEachVisibleObjectInRange(player, Player.class, 2000, p ->
		{
			if ((p == player) || !p.isOnline() || inSameParty(player, p))
			{
				return;
			}
			final Hunt theirHunt = _rbLedger.huntOf(partyKeyOf(p, botIdOf(p)));
			if ((theirHunt != null) && (theirHunt.bossId() == hunt.bossId()))
			{
				rival[0] = partyKeyOf(p, botIdOf(p));
			}
		});
		return rival[0];
	}

	/**
	 * Attack the boss (PvE path; farmNearestMonster skips isRaid). M45: the
	 * guard used to early-return once the boss was TARGETED — but castAtBoss's
	 * doCast() stops the auto-attack loop, so the M27 cadence left the bots
	 * casting at the boss every 3s and never swinging again. Re-issue ATTACK
	 * on every cadence (idempotent); never interrupt an in-flight swing/cast.
	 */
	private void attackBoss(Player player, Hunt hunt)
	{
		if (player.isAttackingNow() || player.isCastingNow())
		{
			return;
		}
		World.getInstance().forEachVisibleObjectInRange(player, org.l2jmobius.gameserver.model.actor.instance.Monster.class, 2500, mb ->
		{
			if ((mb.getId() == hunt.bossId()) && !mb.isDead() && (mb.isRaid() || hunt.epic()))
			{
				if (player.getTarget() != mb)
				{
					player.setTarget(mb);
				}
				player.getAI().setIntention(Intention.ATTACK, mb);
			}
		});
	}

	/**
	 * D4 (0-rb-kill root, 2026-12-18): the engine phantom AI casts no skills
	 * on raid bosses — physical swings alone never break boss regen (3
	 * engages, 0 kills journal-wide). Cast an offensive skill on our own
	 * cadence; never interrupt mid-cast.
	 * M27 (Ashor on Zyrnna): the first viable ONE-skill can be a debuff
	 * ("Slow") — raid bosses resist them by level, so the GCD burned for
	 * nothing every 6s. Damage skills win; any viable skill stays the fallback.
	 */
	private void castAtBoss(Player player, Hunt hunt, long now)
	{
		final org.l2jmobius.gameserver.model.actor.instance.Monster boss = (player.getTarget() instanceof org.l2jmobius.gameserver.model.actor.instance.Monster) ? (org.l2jmobius.gameserver.model.actor.instance.Monster) player.getTarget() : null;
		if ((boss == null) || (boss.getId() != hunt.bossId()) || boss.isDead() || !com.livingworlds.botai.director.RbPlan.bossCastDue(player.isCastingNow(), now, _lastBossCastMs, 3_000L))
		{
			return;
		}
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
			// M46 (0-rb-kill root, 2026-12-23): 411 wasted Might of Heaven casts
			// on Carnamakos (race=CONSTRUCT) - undead-only nukes burn the 3s GCD for
			// zero damage against other races. The engine's own condition gate is truth.
			if (!sk.checkCondition(player, boss, false))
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

	/** Wi 4.5 (§12.5): the officer's rally — grace, GK jump, muster. */
	private void massMuster(Player player, long now)
	{
		final MassState ms = _mass;
		final int myClan = standClanOf(_id);
		if ((ms == null) || ((myClan != ms.clanA) && (myClan != ms.clanB)))
		{
			return;
		}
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

	/** Wi 4.4 (§9.6): PK patrol — roll, travel to a busy foreign anchor,
	 * hunt whites through the L1 PK_HUNT reason, timebox the window. */
	private void pkPatrol(Player player, long now)
	{
		if ((now >= _pkPatrolNextRollMs) && !pkHuntActive() && (_intendedTargetId == 0))
		{
			_pkPatrolNextRollMs = now + 60_000L;
			rollPkPatrol(player, now);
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
	}

	private void rollPkPatrol(Player player, long now)
	{
		final long myParty = partyKeyOf(player, _id);
		final double aggr = _profile == null ? 0.5 : _profile.aggression();
		if (!com.livingworlds.botai.mind.PkPlan.shouldPatrol(aggr, myParty, (int) (now / 60_000L), _pkPatrols.size(), BotAiConfig.PK_HUNT_PER_PARTY_PER_HOUR)
			|| !com.livingworlds.botai.mind.PkPlan.cooldownOk(myParty, now, _pkPatrolEnd, BotAiConfig.PK_HUNT_COOLDOWN_MIN * 60_000L))
		{
			return;
		}
		final var occ = _presence == null ? java.util.Map.<String, Integer>of() : _presence.snapshot(now).occupancyExcept(myParty);
		final java.util.List<com.livingworlds.botai.mind.PkPlan.AnchorOpt> pool = new java.util.ArrayList<>();
		for (com.livingworlds.botai.mind.Anchor a : _anchors)
		{
			pool.add(new com.livingworlds.botai.mind.PkPlan.AnchorOpt(a.name(), a.minLevel(), a.maxLevel(), a.x(), a.y()));
		}
		final var target = com.livingworlds.botai.mind.PkPlan.pickAnchor(pool, occ, player.getLevel(), player.getX(), player.getY());
		if (target == null)
		{
			return;
		}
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

	/** Wi 5.6 fix: the success side of geo-learning — a finished leg proves
	 * its edge with the REAL travel time and the arrival cell feeds the
	 * anchor EMA drift. GK/teleport legs prove nothing about walkability, so
	 * they record the arrival only. */
	private void geoArrival(Player player, long now)
	{
		if ((anchorDistance(player) > 1500) || (_travelLegFrom == null) || (_anchor == null) || (_geoLearned == null))
		{
			return;
		}
		if (!_travelLegGk && !_travelLegFrom.equals(_anchor.name()) && ((now - _travelLegStartMs) < 30 * 60_000L))
		{
			_geoLearned.edgeSucceeded(_travelLegFrom, _anchor.name(), now - _travelLegStartMs);
		}
		_geoLearned.arrival(_anchor.name(), player.getX(), player.getY());
		_travelLegFrom = null;
	}

	/** Travel toward the anchor: escape credit, stuck rescue, reachability. */
	private void anchorTravel(Player player, long now)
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
		creditEscape(player, now);
		if (handleStuck(player, now))
		{
			return;
		}
		pathCheck(player, now);
	}

	/** Wi 5.6 s2: credit the escape vector once the bot actually moves away
	 * from the wedge point (90s confirmation window). */
	private void creditEscape(Player player, long now)
	{
		if (_travel.escapeCheck(now, player.getX(), player.getY()) != com.livingworlds.botai.mind.AnchorTravel.Escape.CREDIT)
		{
			return;
		}
		final int[] vec = _travel.escapeVector();
		_geoLearned.escapeFreed(vec[0], vec[1], vec[2], vec[3]);
		LOGGER.info("BotAi geo: escape freed bot=" + player.getName() + " (vec " + vec[2] + "," + vec[3] + ")");
		_travel.escapeCredited();
	}

	/**
	 * Wi 2.9 stuck detection on a 3-second cadence (mind/AnchorTravel): two
	 * no-move strikes bench the anchor for this bot and trigger a re-pick.
	 * A fighting bot stands still by design: never accrue stuck strikes in
	 * combat (the 4h run benched all 79 anchors this way).
	 */
	private boolean handleStuck(Player player, long now)
	{
		if ((_geoHealer != null) && !player.isInCombat() && _travel.checkDue(now))
		{
			// Wi 5.7 fix: the flag must be the engine's own move intention.
			// Hardcoded true made every stationary non-combat bot (farm wait,
			// REGROUP, GK cooldown) look stuck: 8 strikes -> teleport/demote
			// churn. A bot the engine is NOT moving is idle by choice, not stuck.
			_geoHealer.observe((int) _id, player.getX(), player.getY(), player.getZ(), player.isMoving(), now);
		}
		if (_travel.check(now, player.getX(), player.getY(), player.isInCombat(), anchorDistance(player)) != com.livingworlds.botai.mind.AnchorTravel.Stuck.STRIKE)
		{
			return false;
		}
		// D5: a fresh repick needs its walk window.
		if (!_travel.repickAllowed(now))
		{
			return true;
		}
		_travel.noteRepick(now);
		final String bad = _anchor.name();
		// M26c: the stalled destination is LOCAL (a walk-range target whose
		// A* went silent) — arrive by GK instead of repicking across the map;
		// locality beats churn.
		final double sdist = java.lang.Math.hypot(_anchor.x() - player.getX(), _anchor.y() - player.getY());
		if (BotAiConfig.TRAVEL_GK && (sdist > 1200) && (sdist <= BotAiConfig.TRAVEL_WALK_MAX) && ((now - _lastGkMs) > 60_000L))
		{
			_lastGkMs = now;
			_travelLegGk = true;
			_travel.clear();
			final int j = ((int) (_id % 5) - 2) * 120;
			player.teleToLocation(new Location(_anchor.x() + j, _anchor.y() - j, _anchor.z()), false);
			LOGGER.info("BotAi travel: bot=" + player.getName() + " walk to " + bad + " stalled, GK to it (" + (long) sdist + " units)");
			return true;
		}
		markAnchorBad(bad, now);
		benchStrike(bad);
		_travel.clear();
		// D3: exclude the failed anchor — the relaxation ladder clears
		// personal bads and hands the same spot back.
		if (repickAnchor(player, java.util.Set.of(bad), true))
		{
			LOGGER.info("BotAi travel: bot=" + player.getName() + " stuck at " + bad + ", re-picked " + _anchor.name());
			// M30: a third stuck-repick inside 10 minutes means the ladder is
			// feeding on itself — arrive directly.
			if (_travel.stormArrival(now))
			{
				final int j = ((int) (_id % 5) - 2) * 120;
				player.teleToLocation(new Location(_anchor.x() + j, _anchor.y() - j, _anchor.z()), false);
				_travelLegGk = true;
				LOGGER.info("BotAi travel: bot=" + player.getName() + " stuck storm — direct arrival at " + _anchor.name());
			}
		}
		return true;
	}

	/** Wi 2.9: pre-check reachability instead of greasing a wall forever;
	 * MOVE_TO throttled so the engine's path AI can work. */
	private void pathCheck(Player player, long now)
	{
		if ((now - _lastMoveToMs) < 2000L)
		{
			return;
		}
		_lastMoveToMs = now;
		final Location dest = new Location(_anchor.x(), _anchor.y(), _anchor.z());
		if (GeoEngine.getInstance().canMoveToTarget(player, dest))
		{
			player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, dest));
			return;
		}
		unreachable(player, dest, now);
	}

	/** The anchor has no straight-line path: engine A*, learned route, GK, or the repick ladder. */
	private void unreachable(Player player, Location dest, long now)
	{
		final String bad = _anchor.name();
		final double dist = java.lang.Math.hypot(_anchor.x() - player.getX(), _anchor.y() - player.getY());
		// M26b: mid-range destinations walk on the engine's A* (curves around
		// obstacles; the stuck detector escalates if it truly can't). Only
		// long relocations may GK.
		if (dist <= BotAiConfig.TRAVEL_WALK_MAX)
		{
			player.getAI().setIntention(Intention.MOVE_TO, GeoEngine.getInstance().getValidLocation(player, dest));
			return;
		}
		if (!BotAiConfig.TRAVEL_GK)
		{
			repickLadder(player, bad, now);
			return;
		}
		if ((now - _lastGkMs) > 60_000L)
		{
			if (!routeHop(player, bad))
			{
				// Wi 4.10: §9.8 A5 gatekeeper pattern — dungeons and
				// cross-map hops are unreachable on foot. Jump to the anchor
				// cell itself (a proven valid spawn spot); getValidLocation(
				// player,…) walks from the PLAYER and loops (6918 jumps/10min
				// in the first smoke). The 60s cooldown breaks any residual cycle.
				_lastGkMs = now;
				_travelLegGk = true;
				final int j = ((int) (_id % 5) - 2) * 120;
				player.teleToLocation(new Location(_anchor.x() + j, _anchor.y() - j, _anchor.z()), false);
				LOGGER.info("BotAi travel: bot=" + player.getName() + " GK-jumps to " + bad + " (" + (long) dist + " units, no foot path)");
			}
			return;
		}
		// GK range, within cooldown: wait it out, no bench strike
	}

	/** Wi 5.6: try a learned route through the anchor graph first — a proven
	 * multi-hop walk beats a GK jump and grows the store's statistics.
	 * Teleport hops prove nothing about walkability — the edge only earns
	 * its pass on a walked arrival. @return true when a hop was made. */
	private boolean routeHop(Player player, String bad)
	{
		if (_geoRouter == null)
		{
			return false;
		}
		final String near = nearestAnchorName(player.getX(), player.getY());
		final java.util.List<String> route = _geoRouter.route(near, bad);
		if ((route != null) && (route.size() > 2))
		{
			final com.livingworlds.botai.mind.Anchor hop = anchorByName(route.get(1));
			if (hop != null)
			{
				LOGGER.info("BotAi travel: bot=" + player.getName() + " route " + String.join("->", route));
				_travelLegGk = true;
				player.teleToLocation(new Location(hop.x(), hop.y(), hop.z()), false);
				return true;
			}
		}
		else if ((route != null) && route.isEmpty())
		{
			_geoLearned.edgeFailed(near, bad);
		}
		return false;
	}

	/** D3/D5: bench the unreachable anchor, re-pick elsewhere, farm in place as the last resort. */
	private void repickLadder(Player player, String bad, long now)
	{
		if (!_travel.repickAllowed(now))
		{
			return;
		}
		_travel.noteRepick(now);
		markAnchorBad(bad, now);
		benchStrike(bad);
		// D3: exclude the failed anchor — same ladder-same-spot trap.
		if (repickAnchor(player, java.util.Set.of(bad), true))
		{
			LOGGER.info("BotAi travel: bot=" + player.getName() + " cannot path to " + bad + ", re-picked " + _anchor.name());
			return;
		}
		// No alternative for this level band: farm where we stand instead of
		// grinding the wall forever.
		LOGGER.info("BotAi travel: bot=" + player.getName() + " cannot path to " + bad + " and no alternative — farming in place");
		farmNearestMonster(player);
	}

	/** Wi 4.10 GeoHealer NUDGE; Wi 5.6 s2: a real micro-displacement first —
	 * repicking the goal leaves a physically wedged bot in its pocket. */
	void geoNudge()
	{
		final Player player = hotBots().get(_id);
		if ((player == null) || player.isDead() || player.isInCombat())
		{
			return;
		}
		_travel.clear();
		if (geoMicroEscape(player))
		{
			return; // freed by displacement; the MOVE_TO loop retries the same anchor
		}
		// D3: never re-pick the anchor we are being nudged off.
		if (!repickAnchor(player, _anchor == null ? java.util.Set.of() : java.util.Set.of(_anchor.name()), true))
		{
			farmNearestMonster(player);
		}
		LOGGER.info("BotAi geo: nudge bot=" + player.getName());
	}

	/** The Wi 5.6 s2 escape compass: 8 directions, tried at 256 then 512 units. */
	private static final int[][] ESCAPE_DIRS =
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
		final int[] learned = _geoLearned.bestEscape(cx, cy);
		if ((learned != null) && tryEscapeJump(player, learned[0], learned[1], cx, cy, true))
		{
			return true;
		}
		for (int k = 0; k < 2; k++)
		{
			final int len = (k == 0) ? 256 : 512;
			for (int[] d : ESCAPE_DIRS)
			{
				if (tryEscapeJump(player, d[0] * len, d[1] * len, cx, cy, false))
				{
					return true;
				}
			}
		}
		return false;
	}

	private boolean tryEscapeJump(Player player, int dx, int dy, int cx, int cy, boolean learned)
	{
		final int tx = player.getX() + dx;
		final int ty = player.getY() + dy;
		if (_geoLearned.stuckBlocked(tx / 512, ty / 512, System.currentTimeMillis(), BotAiConfig.GEO_STUCK_TTL_MIN * 60_000L))
		{
			return false; // known wedge — do not jump out of one tree into the next
		}
		final Location valid = GeoEngine.getInstance().getValidLocation(player, new Location(tx, ty, player.getZ()));
		if ((valid != null) && (Math.abs(valid.getX() - player.getX()) + Math.abs(valid.getY() - player.getY()) > 100))
		{
			final long escNow = System.currentTimeMillis();
			_travel.noteEscape(cx, cy, dx, dy, escNow, player.getX(), player.getY());
			player.teleToLocation(valid, false);
			LOGGER.info("BotAi geo: escape bot=" + player.getName() + " cell=" + cx + "|" + cy + " vec=" + dx + "," + dy + (learned ? " (learned)" : ""));
			return true;
		}
		return false;
	}

	// keep the Wi 5.6 javadoc below attached to onMyDeath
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
		// M43: the death counts on the CLUSTER key — the cruma belt ground one
		// victim 15x across neighbouring towers without any single anchor
		// reaching the threshold. Migration excludes the whole belt; only when
		// no out-of-cluster anchor fits the level does the ladder relax to it.
		final java.util.Set<String> cluster = com.livingworlds.botai.mind.AnchorCluster.around(_anchors, _anchor, BotAiConfig.PVP_VICTIM_CLUSTER_RADIUS);
		if (_victimCamp.strike(cluster.stream().min(String::compareTo).orElseGet(_anchor::name), System.currentTimeMillis()))
		{
			markAnchorBad(_anchor.name(), System.currentTimeMillis());
			LOGGER.info("BotAi anti-camp: bot=" + player.getName() + " migrates off " + _anchor.name() + " (+" + (cluster.size() - 1) + " anchor cluster, " + BotAiConfig.PVP_VICTIM_MIGRATE_DEATHS + " deaths in " + BotAiConfig.PVP_VICTIM_CAMP_WINDOW_MIN + "min)");
			// D3/M44: migrate AWAY — out of the whole region, not just the
			// radius cluster (the cruma chain outspans 4k; tower-hopping kept
			// 92% of kills in the belt). When nothing out-of-region fits the
			// level, the bot stays — the documented strict-ladder philosophy;
			// markAnchorBad's TTL stops the ping-pong.
			repickAnchor(player, com.livingworlds.botai.mind.AnchorCluster.leaving(_anchors, _anchor, BotAiConfig.PVP_VICTIM_CLUSTER_RADIUS), true);
		}
	}

	/** Wi 4.10 GeoHealer TELEPORT_SAFE: jump to a valid cell near the anchor. */
	void geoTeleport()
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
		_travel.clear();
		LOGGER.info("BotAi geo: teleported bot=" + player.getName() + " from " + player.getX() + "," + player.getY() + " to a valid cell " + valid.getX() + "," + valid.getY());
	}

	/** Wi 4.10 GeoHealer DEMOTE: hand the hopeless bot back to the engine's cold side. */
	void geoDemote()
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
		return repickAnchor(player, java.util.Set.of(), true);
	}

	/**
	 * Owner 2026-12-18: strict mode (allowBenched=false) never relaxes into
	 * benched anchors — eviction with both agony spots benched flipped the
	 * bot between them every 60s and stalled a 35-minute raid march. When
	 * nothing unbenched exists the bot simply stays until a bench expires.
	 */
	private boolean repickAnchor(Player player, java.util.Set<String> exclude, boolean allowBenched)
	{
		// D5 (Ashel ping-pong): personal bans hold their 60s TTL through
		// every rung — the old ladder cleared them after one pass and a
		// two-anchor bot flipped A<->B every 2s. When everything viable is
		// personally banned, return false: the caller farms in place until
		// the TTLs expire instead of grinding the wall forever.
		final long nowMs = System.currentTimeMillis();
		final int level = player.getLevel();
		java.util.List<com.livingworlds.botai.mind.Anchor> pool = anchorPool(level, exclude, nowMs, true);
		if (allowBenched && pool.isEmpty())
		{
			// Global bench next: contesting a busy anchor still beats farming
			// nothing — but never one this bot personally failed on.
			pool = anchorPool(level, exclude, nowMs, false);
		}
		if (pool.isEmpty())
		{
			return false;
		}
		_anchor = com.livingworlds.botai.mind.SpotPicker.pick(pool, level, java.util.Map.of(), player.getX(), player.getY(), player.getZ());
		return true;
	}

	/** One rung of the relaxation ladder: level window, personal ban, (optionally) the global bench. */
	private java.util.List<com.livingworlds.botai.mind.Anchor> anchorPool(int level, java.util.Set<String> exclude, long nowMs, boolean skipBenched)
	{
		final java.util.List<com.livingworlds.botai.mind.Anchor> pool = new java.util.ArrayList<>();
		for (com.livingworlds.botai.mind.Anchor a : _anchors)
		{
			if (((level < a.minLevel()) || (level > a.maxLevel())) || anchorBad(a.name(), nowMs) || (skipBenched && isBenched(a.name())) || exclude.contains(a.name()))
			{
				continue;
			}
			pool.add(a);
		}
		return pool;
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
		contestDemand(player, anchorKey, claim, myParty, now);
	}

	/** The ultimatum itself: utility decides fight or withdraw. */
	private void contestDemand(Player player, String anchorKey, com.livingworlds.botai.social.SpotClaims.Claim claim, long myParty, long now)
	{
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
			contestWithdraw(player, anchorKey, claim, strengthRatio, now);
		}
	}

	/** §9.1: withdraw — farm a different anchor (with the punitive-hunt answer). */
	private void contestWithdraw(Player player, String anchorKey, com.livingworlds.botai.social.SpotClaims.Claim claim, double strengthRatio, long now)
	{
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
		if (BotAiConfig.ASSIST_SELF_TEST)
		{
			return;
		}
		final Player target = (_intendedTargetId != 0) ? World.getInstance().getPlayer((int) _intendedTargetId) : null;
		if (target == null)
		{
			return;
		}
		if (target.isDead())
		{
			onVictimDead(player, target);
			_fightStartMs = 0;
			_intendedTargetId = 0;
			_attackedTargetId = 0;
			_pressLoggedId = 0;
			return;
		}
		if (!pairAllowed(target))
		{
			_intendedTargetId = 0;
			_attackedTargetId = 0;
			_pressLoggedId = 0;
			return;
		}
		if (watchdogStalemate(player, target))
		{
			return;
		}
		engageTarget(player, target);
	}

	/** Pair cooldown from an earlier stalemate: skip each other entirely. */
	private boolean pairAllowed(Player target)
	{
		final Long cd = _pairCooldownUntil.get(target.getObjectId());
		return (cd == null) || (System.currentTimeMillis() >= cd.longValue());
	}

	/**
	 * P1: unresolved-fight watchdog — two potion-stocked bots can trade heals
	 * forever; disengage and cool the pair off. M49: hp-aware — a wounded
	 * target with a healthy self is pressed to FIGHT_PRESS_MAX_MS instead of
	 * fatiguing at the 45s cap (BOT-2026-056: the cap cut every fight before
	 * the lethal window; 2006 stalemates, 0 kills, SUM(pvpkills) frozen).
	 */
	private boolean watchdogStalemate(Player player, Player target)
	{
		final long now = System.currentTimeMillis();
		if (_fightStartMs == 0)
		{
			_fightStartMs = now;
			return false;
		}
		final double targetHpFrac = hpFrac(target);
		final double selfHpFrac = hpFrac(player);
		final long fightMs = now - _fightStartMs;
		if (com.livingworlds.botai.layers.FightFatigue.pressing(fightMs, targetHpFrac, selfHpFrac))
		{
			// episode, never per-tick: log the press once per fight
			if (_pressLoggedId != target.getObjectId())
			{
				logPressEpisode(player, target, targetHpFrac, selfHpFrac);
			}
			return false;
		}
		if (fightMs <= BotAiConfig.FIGHT_MAX_MS)
		{
			return false;
		}
		_pairCooldownUntil.put(Long.valueOf(target.getObjectId()), Long.valueOf(now + BotAiConfig.PAIR_COOLDOWN_MS));
		LOGGER.info("BotAi disengage: bot=" + player.getName() + " (id=" + _id + ") vs " + target.getName() + " after " + ((now - _fightStartMs) / 1000) + "s (stalemate), cooldown " + (BotAiConfig.PAIR_COOLDOWN_MS / 60000) + "min");
		_fightStartMs = 0;
		_intendedTargetId = 0;
		_attackedTargetId = 0;
		_pressLoggedId = 0;
		player.getAI().setIntention(Intention.ACTIVE);
		player.setTarget(null);
		repickAnchor(player);
		return true;
	}

	/** M49: current hp as a fraction of max (1.0 when max is unknown). */
	private static double hpFrac(Player c)
	{
		return c.getMaxHp() > 0 ? c.getCurrentHp() / (double) c.getMaxHp() : 1.0;
	}

	/** M49: the press episode logs once per fight (the flag flip lives here). */
	private void logPressEpisode(Player player, Player target, double targetHpFrac, double selfHpFrac)
	{
		_pressLoggedId = target.getObjectId();
		if (LOGGER.isLoggable(java.util.logging.Level.INFO))
		{
			LOGGER.info("BotAi press: bot=" + player.getName() + " (id=" + _id + ") vs " + target.getName()
				+ " (hp=" + Math.round(targetHpFrac * 100) + "%, self " + Math.round(selfHpFrac * 100) + "%) — extending past "
				+ (BotAiConfig.FIGHT_MAX_MS / 1000) + "s");
		}
	}

	/**
	 * Engine paths pair setTarget with setIntention (see
	 * LivingPartyTravel.defend): ATTACK without a target set is not acted on.
	 * Log once per victim switch.
	 */
	private void engageTarget(Player player, Player target)
	{
		if (!target.isSpawned())
		{
			return;
		}
		if (_attackedTargetId != target.getObjectId())
		{
			_attackedTargetId = target.getObjectId();
			_fightStartMs = System.currentTimeMillis();
			LOGGER.info(attackLogLine(player, target));
		}
		player.setTarget(target);
		player.getAI().setIntention(Intention.ATTACK, target);
	}

	/**
	 * Attribution only for victims we actually attacked (a corpse we merely
	 * scanned may have died to a monster). P3: victim flag state at the kill —
	 * a white victim means the killer went PK/red and the §8.6 karma gate
	 * engages.
	 */
	private void onVictimDead(Player player, Player target)
	{
		if (_attackedTargetId != target.getObjectId())
		{
			return;
		}
		LOGGER.info(killLogLine(player, target));
		// M34: a slain victim closes every punitive hunt on it.
		com.livingworlds.botai.social.ContestPunish.onKill(target.getObjectId());
		// M35: a murderer's kill while rampaging counts as a claim (the
		// ascent itself is karma-driven, see the tick poll).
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
		// meta carries the victim's flag state for the kill counters:
		// 1 = innocent victim (a PK), 0 = flagged/karma fight.
		event(com.livingworlds.botai.events.BotEventType.KILL, target.getObjectId(), (target.getPvpFlag() == 0 && target.getKarma() <= 0) ? 1 : 0);
		// M38: this kill IS the incident the director must see.
		recordKillForKpi(_anchor == null ? "field" : _anchor.name());
		final boolean vendetta = vendettaBetween(target);
		// Wi 3.4: write the grudge HERE — the FSM DEATH events carry
		// targetId=0 and GrudgeService rightly drops them, so the runtime
		// pipeline never recorded anything.
		if (_grudges != null)
		{
			final Party mine = player.getParty();
			_grudges.onBotDeath((int) botIdOf(target), player.getObjectId(), false, _anchor == null ? "field" : _anchor.name(), (mine != null) && (mine.getMemberCount() > 1), player.getKarma(), vendetta ? com.livingworlds.botai.social.FactionAxis.grudgeBoost() : 0);
			economyOnKill(player, target);
		}
		countMassDeath(target);
		killWarEvents(player, target, vendetta);
	}

	/** Wi 4.6 (§9.4): a Ketra/Varka vendetta — hostile stand clans inside a faction zone. */
	private boolean vendettaBetween(Player target)
	{
		return BotAiConfig.FACTION_AXIS_ENABLED
			&& com.livingworlds.botai.social.FactionAxis.inFactionZone(_anchor == null ? "" : _anchor.name())
			&& com.livingworlds.botai.social.FactionAxis.hostile(com.livingworlds.botai.social.FactionAxis.of(standClanOf(_id)), com.livingworlds.botai.social.FactionAxis.of(standClanOf(botIdOf(target))));
	}

	/** Wi 4.5: a mass-battle death counts for the officer's loss tally. */
	private void countMassDeath(Player target)
	{
		final MassState msK = _mass;
		if ((msK == null) || !msK.active)
		{
			return;
		}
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

	/** The kill's war_event rows: faction vendetta, pk-patrol PK, honored contest. */
	private void killWarEvents(Player player, Player target, boolean vendetta)
	{
		warEventVendetta(target, vendetta);
		warEventPkPatrol(player, target);
		warEventContest(player, target);
	}

	/** Wi 4.6 (§9.4): a Ketra/Varka vendetta — hostile stand clans inside a faction zone. */
	private void warEventVendetta(Player target, boolean vendetta)
	{
		if ((_warEvents != null) && vendetta)
		{
			_warEvents.record("SKIRMISH", null, standClanOf(_id) > 0 ? standClanOf(_id) : null, standClanOf(botIdOf(target)) > 0 ? standClanOf(botIdOf(target)) : null, standClanOf(_id) > 0 ? standClanOf(_id) : null, 2, _anchor == null ? "field" : _anchor.name(), "faction");
		}
	}

	/** Wi 4.4 (§9.6): a patrol kill of a white victim is PK — the killer
	 * carries karma from here on (engine side). */
	private void warEventPkPatrol(Player player, Player target)
	{
		if ((_warEvents != null) && pkHuntActive() && (target.getPvpFlag() == 0) && (target.getKarma() == 0))
		{
			final Party minePK = player.getParty();
			_warEvents.record("PK", null, player.getClanId() > 0 ? player.getClanId() : null, target.getClanId() > 0 ? target.getClanId() : null, null, (minePK != null ? minePK.getMemberCount() : 1) + 1, _pkPatrolAnchor == null ? "field" : _pkPatrolAnchor, "pk-patrol by " + String.valueOf(partyLeaderOf(partyKeyOf(player, _id))));
		}
	}

	/** Wi 4.1 (§9.1): a kill inside an honored ultimatum is a spot contest
	 * outcome — war_event row, winner = killer side. */
	private void warEventContest(Player player, Player target)
	{
		if ((_warEvents != null) && (_contestPartyKey != 0) && (partyKeyOf(target, botIdOf(target)) == _contestPartyKey))
		{
			final Party mineK = player.getParty();
			final int participants = (mineK != null ? mineK.getMemberCount() : 1) + 2;
			_warEvents.record("SPOT_CONTEST", null, player.getClanId() > 0 ? player.getClanId() : null, target.getClanId() > 0 ? target.getClanId() : null, player.getClanId() > 0 ? player.getClanId() : null, participants, _anchor == null ? "field" : _anchor.name(), "contest-kill by " + String.valueOf(partyLeaderOf(partyKeyOf(player, _id))));
		}
	}

	private String killLogLine(Player player, Player target)
	{
		final Party kp = player.getParty();
		final Party vp = target.getParty();
		return "BotAi kill: bot=" + player.getName() + " (id=" + _id + ", party=" + ((kp != null) && (kp.getLeader() != null) ? kp.getLeader().getObjectId() : 0) + ", at=" + player.getX() + "," + player.getY() + ") slew player=" + target.getName() + " (objectId=" + target.getObjectId() + ", party=" + ((vp != null) && (vp.getLeader() != null) ? vp.getLeader().getObjectId() : 0) + ", at=" + target.getX() + "," + target.getY() + ", victimFlag=" + target.getPvpFlag() + ", victimKarma=" + target.getKarma() + ", killerKarma=" + player.getKarma() + ")";
	}

	private String attackLogLine(Player player, Player target)
	{
		final Party ap = player.getParty();
		final Party tpk = target.getParty();
		return "BotAi attack: bot=" + player.getName() + " (id=" + _id + ", party=" + ((ap != null) && (ap.getLeader() != null) ? ap.getLeader().getObjectId() : 0) + ", at=" + player.getX() + "," + player.getY() + ") -> player=" + target.getName() + " (objectId=" + target.getObjectId() + ", party=" + ((tpk != null) && (tpk.getLeader() != null) ? tpk.getLeader().getObjectId() : 0) + ", at=" + target.getX() + "," + target.getY() + ", best=" + (_bestTarget == null ? "?" : _bestTarget.hostility()) + ")";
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
