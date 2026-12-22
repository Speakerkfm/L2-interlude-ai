package com.livingworlds.botai.director;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 4.2 (§9.2): game-free planning rules for raid-boss hunts in the lower
 * band (20–76). The engine-side scheduler feeds snapshots in; these pure
 * functions decide assignments, cooldowns and benching.
 */
public final class RbPlan
{
	public record RbTarget(int bossId, String name, int level, int x, int y, int z)
	{
		public String anchorKey()
		{
			return "rb-" + bossId;
		}
	}

	public record PartyRef(long partyKey, int level, int x, int y, int z, boolean idle, int members, int maxMemberLevel)
	{
		/** Compat view: a party described by one level — its highest is that level. */
		public PartyRef(long partyKey, int level, int x, int y, int z, boolean idle, int members)
		{
			this(partyKey, level, x, y, z, idle, members, level);
		}
	}

	/** Every eligibility gate a party must pass before distance ranking. */
	private static boolean huntable(PartyRef p, RbTarget rb, int band)
	{
		if (!p.idle())
		{
			return false;
		}
		if (Math.abs(p.level() - rb.level()) > band)
		{
			return false;
		}
		// M45: the stock raid curse (Creature.java) strikes any character
		// above boss level + 8 — the old gate saw the representative's level
		// only, so one lv44 member marched a lv36 party at Zyrnna (lv34) and
		// spent the fight cursed. Gate the HIGHEST member.
		return (p.maxMemberLevel() <= (rb.level() + 8)) && (p.level() >= 20) // mass PvP starts at 20 (§9.1)
			// Owner 2026-12-18: a raid boss is not a solo/duo errand — Orinlin
			// (solo, lv20) was assigned a lv25 RB and walked 35 min to a guaranteed wipe.
			&& (p.members() >= BotAiConfig.RB_HUNT_MIN_MEMBERS);
	}
	/** Finish-pass verdicts for a running hunt (F2, Coreus episode). */
	public enum HuntEnd
	{
		CREDIT_KILL,
		CLOSE_NO_CREDIT,
		WIPE_BENCH,
		DROP_ORPHAN,
		EXPIRE_IDLE,
		EXPIRE_STALE,
		KEEP
	}

	private RbPlan()
	{
	}

	/**
	 * F1 (Coreus episode, 2026-12-18): an assigned hunt outranks war-zone
	 * noise — the party sat in agony ENGAGE/pursue-lost cycles for 15 min and
	 * never took a step to its boss. Only survival states block the march:
	 * RETREAT (fleeing for its life) and DEAD. Everything else — including a
	 * chase of a lost farm target — yields to the hunt.
	 */
	public static boolean huntTravels(boolean huntAssigned, com.livingworlds.botai.layers.CombatState state)
	{
		return huntAssigned && (state != com.livingworlds.botai.layers.CombatState.RETREAT) && (state != com.livingworlds.botai.layers.CombatState.DEAD);
	}

	/**
	 * A-fix (Kelyr episode, 2026-12-18): the leader carries the hunt after a
	 * party break — but a live party thinned below the raid minimum abandons
	 * it instead of marching a suicide onto the boss (Orinlin lesson).
	 */
	public static boolean carryHunt(int liveMembers)
	{
		return liveMembers >= BotAiConfig.RB_HUNT_MIN_MEMBERS;
	}

	/**
	 * M5 (movement stability, 2026-12-18): the engine reshuffles organic
	 * parties wholesale every few minutes — the hunt keyed to a dead party
	 * died with it (6 melts in 13 min on the live stand, 0 hunts finished).
	 * Re-key the hunt to the live party that retained the most original
	 * members; below the raid minimum overlap the hunt stays dead.
	 */
	public static Long migrateHuntTarget(long oldKey, java.util.Set<Long> snapshot, int minOverlap, java.util.Map<Long, java.util.Set<Long>> livePartyMembers, java.util.Set<Long> busyKeys)
	{
		Long best = null;
		int bestOverlap = 0;
		for (java.util.Map.Entry<Long, java.util.Set<Long>> e : livePartyMembers.entrySet())
		{
			if ((e.getKey().longValue() == oldKey) || busyKeys.contains(e.getKey()))
			{
				continue;
			}
			int overlap = 0;
			for (Long id : e.getValue())
			{
				if (snapshot.contains(id))
				{
					overlap++;
				}
			}
			if ((overlap > bestOverlap) && (overlap >= minOverlap))
			{
				bestOverlap = overlap;
				best = e.getKey();
			}
		}
		return best;
	}

	/**
	 * M13 (2026-12-19): the engine's errand planner pulls hunting-party
	 * members out one by one and the quorum dies at the boss's door
	 * (Halendil: hunt assigned 10:17, melted 10:32, a minute from the boss).
	 * Re-form the party from its assign-time snapshot: only online members
	 * who left (or never joined) and are not held by another party return,
	 * capped per tick to avoid a stampede.
	 */
	public static java.util.List<Long> stabilizeRecruits(java.util.Set<Long> snapshot, java.util.Set<Long> currentMembers, java.util.Set<Long> onlineIds, java.util.Set<Long> inAnotherParty, int cap)
	{
		final java.util.List<Long> recruits = new java.util.ArrayList<>();
		for (Long id : snapshot)
		{
			if ((id == null) || currentMembers.contains(id) || !onlineIds.contains(id) || inAnotherParty.contains(id))
			{
				continue;
			}
			recruits.add(id);
			if (recruits.size() >= cap)
			{
				break;
			}
		}
		return recruits;
	}
	/** M25: hunt carriers can orbit an obstacle at a constant radius — the
	 * coordinate-delta stall check never fires because the bot keeps moving.
	 * Distance-to-boss progress is the honest signal: if the best distance
	 * seen hasn't improved within the window, the march is going nowhere. */
	public static boolean distanceProgressStale(final long bestDistAgeMs, final int rbDist, final int attackRange)
	{
		return (bestDistAgeMs > 30_000L) && (rbDist > attackRange);
	}

	/**
	 * D4 (2026-12-18, 0-rb-kill root): the engine phantom AI never casts on
	 * raid bosses (0 skill uses journal-wide), and physical swings alone do
	 * not out-damage boss regen. The hunt branch casts on its own cadence;
	 * a mid-cast bot is never interrupted.
	 */
	public static boolean bossCastDue(boolean castingNow, long nowMs, long lastCastMs, long cdMs)
	{
		return !castingNow && ((nowMs - lastCastMs) >= cdMs);
	}

	/**
	 * F2: finish-pass outcome for a running hunt. A dissolved party (nobody
	 * left in the hot roster) drops its hunt quietly — no bench, no kill
	 * credit. A boss slain with no engagement from this party closes the hunt
	 * without credit (someone else's kill must not decorate our log).
	 */
	public static HuntEnd finish(boolean partySeen, boolean bossDead, boolean allDead, boolean engaged)
	{
		if (!partySeen)
		{
			return HuntEnd.DROP_ORPHAN;
		}
		if (bossDead)
		{
			return engaged ? HuntEnd.CREDIT_KILL : HuntEnd.CLOSE_NO_CREDIT;
		}
		if (allDead)
		{
			return HuntEnd.WIPE_BENCH;
		}
		return HuntEnd.KEEP;
	}

	/**
	 * M37: finish() only reacts to events (kill, wipe, dissolve) — a party
	 * that never reaches the boss or never ends its fight leaves the hunt
	 * squatting a concurrent slot forever. Boot of 2026-12-20: 13 assigned,
	 * 5 closed by events, the remaining 8 zombies filled MAX_CONCURRENT=8
	 * within 40 minutes and the assignment loop broke before scanning a
	 * single boss for the next 36 hours. An idle hunt dies at the engage
	 * deadline (marches run long — Queen Ant is a 53k-unit walk plus GK
	 * legs); an engaged hunt dies at the total cap (a fight an hour long
	 * is not winnable — boss regen beats it, see D4).
	 */
	public static HuntEnd deadlineEnd(boolean engaged, long ageMs)
	{
		if (!engaged && (ageMs >= BotAiConfig.RB_HUNT_ENGAGE_DEADLINE_MIN * 60_000L))
		{
			return HuntEnd.EXPIRE_IDLE;
		}
		if (engaged && (ageMs >= BotAiConfig.RB_HUNT_TOTAL_CAP_MIN * 60_000L))
		{
			return HuntEnd.EXPIRE_STALE;
		}
		return HuntEnd.KEEP;
	}

	/**
	 * M36 (owner request 2026-12-20): a boss standing in a crowd is a party
	 * grinder, not a target. Carnamakos camps inside the cruma contest zerg
	 * (10-18 parties): hunt parties walked in, got pulled apart by the war
	 * and thinned ("thinned, hunt eagerly migrated" x3 in 5 min, 9 engages,
	 * 0 kills overnight). Foreign parties near the live boss above the limit
	 * park the boss for this window.
	 */
	public static boolean zergBlocked(int foreignPartiesNear, int limit)
	{
		return foreignPartiesNear >= limit;
	}

	/**
	 * Idle parties inside the level band and the hunt radius around the boss,
	 * best value first (M18: value = distance − 2000·members — a bigger party
	 * is worth 2k of distance per extra member), capped at {@code maxParties}
	 * per window (§9.2: 1–2).
	 */
	public static List<Long> pickParties(RbTarget rb, List<PartyRef> parties, int maxParties, int radius, int band, java.util.Set<Long> holders)
	{
		record Cand(long key, long dist, int level, int members)
		{
			long value()
			{
				return dist - (members * 2000L);
			}
		}
		final List<Cand> cands = new ArrayList<>();
		for (PartyRef p : parties)
		{
			if (!huntable(p, rb, band))
			{
				continue;
			}
			// M33: a party holding a farm spot is not free labor — the hunt
			// march never consolidates while the ultimatum stream keeps the
			// members pinned (party 268474819 held cruma-tower-3 for a whole
			// epic-29006 assignment: 57 re-join lines, zero departure).
			if (holders.contains(Long.valueOf(p.partyKey())))
			{
				continue;
			}
			final long dx = p.x() - rb.x();
			final long dy = p.y() - rb.y();
			final long dist = (long) Math.sqrt((dx * dx) + (dy * dy));
			if (dist > radius)
			{
				continue;
			}
			cands.add(new Cand(p.partyKey(), dist, p.level(), p.members()));
		}
		cands.sort((a, b) -> Long.compare(a.value(), b.value()));
		final List<Long> out = new ArrayList<>();
		for (Cand c : cands)
		{
			if (out.size() >= maxParties)
			{
				break;
			}
			out.add(c.key());
		}
		return out;
	}

	/** A party finishing a hunt waits {@code rbHuntCooldownMin} for the next. */
	public static boolean cooldownOk(long partyKey, long nowMs, Map<Long, Long> lastHuntEndByParty)
	{
		final Long last = lastHuntEndByParty.get(partyKey);
		return (last == null) || (nowMs - last >= BotAiConfig.RB_HUNT_COOLDOWN_MIN * 60_000L);
	}

	/** A boss whose hunters wiped is benched for an hour. */
	public static boolean benched(String anchorKey, long nowMs, Map<String, Long> benchedUntil)
	{
		final Long until = benchedUntil.get(anchorKey);
		return (until == null) || (nowMs >= until);
	}
}
