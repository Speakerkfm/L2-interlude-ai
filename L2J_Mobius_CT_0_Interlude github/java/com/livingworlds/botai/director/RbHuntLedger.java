package com.livingworlds.botai.director;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * R2 (2026-12-22): the raid-hunt lifecycle state machine, extracted from
 * BotAiBootstrap.rbHuntTick (cognitive complexity 315). Owns every mutable
 * piece of hunt state and applies the lifecycle transitions; the kernel
 * collects engine facts (party snapshots, boss aliveness, positions), applies
 * the effects (logs, war_events, hunt pins) and keeps every log format
 * byte-stable. The unit harness (tests/java/RbHuntLedgerTest.java) pins the
 * behavior closed by the M5-M37 live-stand episodes.
 *
 * Preserved quirks (documented, not "fixed" here):
 * - A hunt that MIGRATEs keeps its old map key until the next maintenance
 *   pass drops it (the original deferred the re-put after the loop).
 * - Engagement is only recorded while war_events persistence is up.
 * - CREDIT_KILL does not unpin members (they stay engine-hot); every other
 *   ending unpins.
 */
public final class RbHuntLedger
{
	/** One created assignment: party key, the new hunt record, 1-based slot on the boss. */
	public record Assignment(long partyKey, Hunt hunt, int slotOnBoss)
	{
	}

	/** Lifecycle verdict for one hunt in the maintenance pass. */
	public record End(Outcome outcome, Long migrateTo)
	{
		public enum Outcome
		{
			KEEP,
			/** M5: dissolved party — re-key to the live core, apply AFTER the pass. */
			MIGRATE,
			DROP_ORPHAN,
			CLOSE_NO_CREDIT,
			CREDIT_KILL,
			WIPE_BENCH,
			EXPIRE_IDLE,
			EXPIRE_STALE
		}
	}

	/** WIPE_BENCH / EXPIRE_STALE park the boss for an hour. */
	static final long BENCH_1H_MS = 3_600_000L;
	/** EXPIRE_IDLE (march never arrived) parks the boss for ten minutes. */
	static final long BENCH_10MIN_MS = 600_000L;
	/** M33: a recruit that silently failed to re-join three times. */
	static final long REJOIN_BACKOFF_MS = 300_000L;

	private final Map<Long, Hunt> _byKey = new ConcurrentHashMap<>();
	private final Map<String, Long> _benchedUntil = new ConcurrentHashMap<>();
	private final Map<Long, Long> _lastEndByParty = new ConcurrentHashMap<>();
	private final Set<Long> _engaged = java.util.Collections.newSetFromMap(new ConcurrentHashMap<>());
	private final Map<Long, Integer> _rejoinFails = new ConcurrentHashMap<>();
	private final Map<Long, Long> _rejoinUntil = new ConcurrentHashMap<>();

	// ---- queries ---------------------------------------------------------------

	public int size()
	{
		return _byKey.size();
	}

	public boolean active(long key)
	{
		return _byKey.containsKey(key);
	}

	public Hunt huntOf(long key)
	{
		return _byKey.get(key);
	}

	public boolean engaged(long key)
	{
		return _engaged.contains(key);
	}

	/** Snapshot of the hunt keys - safe to mutate the ledger while iterating it. */
	public Set<Long> keys()
	{
		return new HashSet<>(_byKey.keySet());
	}

	/** Snapshot of the hunts for the coordinate-refresh pass. */
	public Map<Long, Hunt> entries()
	{
		return new HashMap<>(_byKey);
	}

	public int countOnBoss(int bossId)
	{
		int n = 0;
		for (Hunt h : _byKey.values())
		{
			if (h.bossId() == bossId)
			{
				n++;
			}
		}
		return n;
	}

	/** Is this boss parked for the window (wipe/expiry bench)? */
	public boolean benched(String anchorKey, long now)
	{
		return !RbPlan.benched(anchorKey, now, _benchedUntil);
	}

	/** Removes the hunt under the key and clears its engagement; null when it carried nothing. */
	public Hunt remove(long key)
	{
		final Hunt removed = _byKey.remove(key);
		if (removed != null)
		{
			_engaged.remove(key);
		}
		return removed;
	}

	// ---- engagement (Wi 5.7: first contact with the boss = engage) --------------

	/** Marks first contact; false when this party was already engaged. */
	public boolean tryEngage(long key)
	{
		return _engaged.add(key);
	}

	// ---- M33 rejoin backoff -----------------------------------------------------

	public boolean rejoinBlocked(long recruitId, long now)
	{
		final Long until = _rejoinUntil.get(recruitId);
		return (until != null) && (now < until.longValue());
	}

	public void noteRejoinOk(long recruitId)
	{
		_rejoinFails.remove(recruitId);
	}

	/** @return true when this failure was the third - the 5min backoff just started. */
	public boolean noteRejoinFailed(long recruitId, long now)
	{
		final int fails = _rejoinFails.merge(recruitId, Integer.valueOf(1), Integer::sum);
		if (fails >= 3)
		{
			_rejoinFails.remove(recruitId);
			_rejoinUntil.put(recruitId, Long.valueOf(now + REJOIN_BACKOFF_MS));
			return true;
		}
		return false;
	}

	// ---- lifecycle ----------------------------------------------------------------

	/**
	 * Verdict + state transition for one hunt. Facts in (party seen, boss dead,
	 * party all dead, live member map for M5 migration), effects out: the kernel
	 * applies logs, war_events and member pins per the outcome.
	 */
	public End end(long key, Hunt hunt, boolean partySeen, boolean bossDead, boolean allDead, long now, Map<Long, Set<Long>> liveMembers)
	{
		RbPlan.HuntEnd end = RbPlan.finish(partySeen, bossDead, allDead, _engaged.contains(key));
		// M37: expiry only when no event won - a 61-minute kill still gets credit.
		if (end == RbPlan.HuntEnd.KEEP)
		{
			end = RbPlan.deadlineEnd(_engaged.contains(key), now - hunt.assignedAt());
		}
		switch (end)
		{
			case DROP_ORPHAN:
				// M5: hand the hunt to the live party that kept the core instead
				// of killing a 10-minute march with a 2-minute party key.
				final Long mig = RbPlan.migrateHuntTarget(key, hunt.members(), BotAiConfig.RB_HUNT_MIN_MEMBERS, liveMembers, _byKey.keySet());
				if (mig != null)
				{
					_engaged.remove(key);
					return new End(End.Outcome.MIGRATE, mig);
				}
				_byKey.remove(key);
				_engaged.remove(key);
				return new End(End.Outcome.DROP_ORPHAN, null);
			case CLOSE_NO_CREDIT:
				_byKey.remove(key);
				_engaged.remove(key);
				return new End(End.Outcome.CLOSE_NO_CREDIT, null);
			case CREDIT_KILL:
				_lastEndByParty.put(key, Long.valueOf(now));
				_byKey.remove(key);
				_engaged.remove(key);
				return new End(End.Outcome.CREDIT_KILL, null);
			case WIPE_BENCH:
				_benchedUntil.put(hunt.anchorKey(), Long.valueOf(now + BENCH_1H_MS));
				_lastEndByParty.put(key, Long.valueOf(now));
				_byKey.remove(key);
				_engaged.remove(key);
				return new End(End.Outcome.WIPE_BENCH, null);
			case EXPIRE_IDLE:
				_byKey.remove(key);
				_engaged.remove(key);
				_lastEndByParty.put(key, Long.valueOf(now));
				_benchedUntil.put(hunt.anchorKey(), Long.valueOf(now + BENCH_10MIN_MS));
				return new End(End.Outcome.EXPIRE_IDLE, null);
			case EXPIRE_STALE:
				_byKey.remove(key);
				_engaged.remove(key);
				_lastEndByParty.put(key, Long.valueOf(now));
				_benchedUntil.put(hunt.anchorKey(), Long.valueOf(now + BENCH_1H_MS));
				return new End(End.Outcome.EXPIRE_STALE, null);
			default:
				return new End(End.Outcome.KEEP, null);
		}
	}

	/** Deferred M5 migration apply (the maintenance pass collects, then puts). */
	public void put(long key, Hunt hunt)
	{
		_byKey.put(key, hunt);
	}

	/** Live-coordinate refresh: hunt records are immutable, replace wholesale. */
	public void refresh(long key, Hunt updated)
	{
		_byKey.put(key, updated);
	}

	/** M9 eager migration (adapter path): re-key immediately, keep engaged clean. */
	public boolean rekey(long oldKey, long newKey, Hunt hunt)
	{
		if (_byKey.remove(oldKey) == null)
		{
			return false;
		}
		_engaged.remove(oldKey);
		_byKey.put(newKey, hunt);
		return true;
	}

	// ---- assignment ------------------------------------------------------------------

	/**
	 * Benched/cooldown/cap filtering plus hunt creation for one boss window.
	 * The kernel supplies party refs and member snapshots (facts), spot holders
	 * and the epic-vs-rb caps; the ledger decides who hunts. {@code anchorKey}
	 * is passed in because epics key as "epic-&lt;id&gt;", not RbTarget's "rb-&lt;id&gt;".
	 */
	public List<Assignment> assign(long now, RbPlan.RbTarget target, String anchorKey, boolean epic, int cap, int radius, Map<Long, RbPlan.PartyRef> refs, Map<Long, Set<Long>> liveMembers, Set<Long> holders)
	{
		if (!RbPlan.benched(anchorKey, now, _benchedUntil))
		{
			return List.of();
		}
		int assignedHere = countOnBoss(target.bossId());
		if (assignedHere >= cap)
		{
			return List.of();
		}
		final List<RbPlan.PartyRef> free = new ArrayList<>();
		for (RbPlan.PartyRef r : refs.values())
		{
			if (_byKey.containsKey(Long.valueOf(r.partyKey())) || !RbPlan.cooldownOk(r.partyKey(), now, _lastEndByParty))
			{
				continue;
			}
			free.add(r);
		}
		final List<Long> picked = RbPlan.pickParties(target, free, cap - assignedHere, radius, 7, holders);
		final List<Assignment> out = new ArrayList<>();
		for (Long pk : picked)
		{
			// M5: snapshot the member ids — parties reshuffle, the hunt must
			// survive by identity, not by key.
			final Set<Long> snapshot = liveMembers.get(pk);
			final Hunt hunt = new Hunt(target.bossId(), anchorKey, target.name(), target.level(), target.x(), target.y(), target.z(), epic, snapshot == null ? Set.of() : Set.copyOf(snapshot), now);
			_byKey.put(pk, hunt);
			assignedHere++;
			out.add(new Assignment(pk, hunt, assignedHere));
		}
		return out;
	}
}
