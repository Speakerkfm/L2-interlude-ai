package com.livingworlds.botai.layers;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Party focus broadcast (Wi 1.4, §12.2): the leader publishes the target the
 * party should burn down; members read the party's current focus on their L1
 * tick. Entries carry a TTL so a leader that dies or loses the target cannot
 * pin the party to a ghost — refresh means republish.
 */
public final class FocusBus
{
	/** M39: claim denials (§12.4 overkill guard) — the l2admin feature gauge. */
	public static final java.util.concurrent.atomic.AtomicLong DENIED = new java.util.concurrent.atomic.AtomicLong();
	/** One published focus: who leads, what to burn, until when. */
	public record Focus(long leaderId, long targetObjectId, long expiresAtMs)
	{
	}

	private final Map<Long, Focus> _focusByParty = new ConcurrentHashMap<>();
	/** §12.4 overkill control: per party, per target — who attacks it and until when. */
	private final Map<Long, Map<Long, List<Claim>>> _claimsByParty = new ConcurrentHashMap<>();

	public FocusBus()
	{
	}

	/** One attacker's slot on a target. */
	private record Claim(long botId, long expiresAtMs)
	{
	}

	/**
	 * §12.4: asks for an attacker slot on the target. Granted while fewer than
	 * {@code limit} live claims hold it (a holder re-claims its own slot);
	 * denied for the surplus attacker, who switches to the next scoring
	 * target. Claims expire like focus entries — cleanup is lazy, on read.
	 */
	public boolean claim(long partyId, long botId, long targetObjectId, int limit, long ttlMs)
	{
		if ((partyId == 0) || (limit <= 0) || (ttlMs <= 0))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		// §10 map-growth: this party's fully-expired target lists drop now — a
		// dissolved party (one that never claims again) must not linger as shells.
		final Map<Long, List<Claim>> stale = _claimsByParty.get(partyId);
		if (stale != null)
		{
			stale.entrySet().removeIf(e -> e.getValue().stream().noneMatch(c -> c.expiresAtMs() > now));
			if (stale.isEmpty())
			{
				_claimsByParty.remove(partyId, stale);
			}
		}
		final Map<Long, List<Claim>> partyClaims = _claimsByParty.computeIfAbsent(partyId, k -> new ConcurrentHashMap<>());
		final List<Claim> claims = partyClaims.computeIfAbsent(targetObjectId, k -> new CopyOnWriteArrayList<>());
		claims.removeIf(c -> c.expiresAtMs() <= now);
		if (claims.stream().anyMatch(c -> c.botId() == botId))
		{
			claims.removeIf(c -> c.botId() == botId); // refresh own slot
		}
		else
		{
			if (claims.size() >= limit)
			{
				DENIED.incrementAndGet(); // M39
				return false;
			}
		}
		claims.add(new Claim(botId, now + ttlMs));
		return true;
	}

	/** Leader-side: publish or retarget the party's focus (refreshes the TTL). */
	public void publish(long partyId, long leaderId, long targetObjectId, long ttlMs)
	{
		if ((partyId == 0) || (ttlMs <= 0))
		{
			return; // no real party / already-expired entry: publish nothing
		}
		final long now = System.currentTimeMillis();
		// §10 map-growth: opportunistic sweep — a dead party's expired focus has
		// no readers left; this is the only pass that will ever drop it.
		_focusByParty.values().removeIf(f -> f.expiresAtMs() <= now);
		_focusByParty.put(partyId, new Focus(leaderId, targetObjectId, now + ttlMs));
	}

	/** Member-side: the party's live focus, or null when none/expired. */
	public Focus current(long partyId)
	{
		final Focus f = _focusByParty.get(partyId);
		if (f == null)
		{
			return null;
		}
		if (f.expiresAtMs() <= System.currentTimeMillis())
		{
			_focusByParty.remove(partyId, f);
			return null;
		}
		return f;
	}
}
