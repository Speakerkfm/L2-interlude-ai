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

	public record PartyRef(long partyKey, int level, int x, int y, int z, boolean idle, int members)
	{
	}

	private RbPlan()
	{
	}

	/**
	 * Idle parties inside the level band and the hunt radius around the boss,
	 * nearest first, capped at {@code maxParties} per window (§9.2: 1–2).
	 */
	public static List<Long> pickParties(RbTarget rb, List<PartyRef> parties, int maxParties, int radius, int band)
	{
		record Cand(long key, long dist, int level)
		{
		}
		final List<Cand> cands = new ArrayList<>();
		for (PartyRef p : parties)
		{
			if (!p.idle())
			{
				continue;
			}
			if (Math.abs(p.level() - rb.level()) > band)
			{
				continue;
			}
			if (p.level() < 20)
			{
				continue; // mass PvP starts at 20 (§9.1)
			}
			// Owner 2026-12-18: a raid boss is not a solo/duo errand — Orinlin
			// (solo, lv20) was assigned a lv25 RB and walked 35 min to a guaranteed wipe.
			if (p.members() < BotAiConfig.RB_HUNT_MIN_MEMBERS)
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
			cands.add(new Cand(p.partyKey(), dist, p.level()));
		}
		cands.sort((a, b) -> Long.compare(a.dist(), b.dist()));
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
