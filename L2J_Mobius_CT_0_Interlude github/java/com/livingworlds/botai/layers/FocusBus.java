package com.livingworlds.botai.layers;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Party focus broadcast (Wi 1.4, §12.2): the leader publishes the target the
 * party should burn down; members read the party's current focus on their L1
 * tick. Entries carry a TTL so a leader that dies or loses the target cannot
 * pin the party to a ghost — refresh means republish.
 */
public final class FocusBus
{
	/** One published focus: who leads, what to burn, until when. */
	public record Focus(long leaderId, long targetObjectId, long expiresAtMs)
	{
	}

	private final Map<Long, Focus> _focusByParty = new ConcurrentHashMap<>();

	public FocusBus()
	{
	}

	/** Leader-side: publish or retarget the party's focus (refreshes the TTL). */
	public void publish(long partyId, long leaderId, long targetObjectId, long ttlMs)
	{
		if ((partyId == 0) || (ttlMs <= 0))
		{
			return; // no real party / already-expired entry: publish nothing
		}
		_focusByParty.put(partyId, new Focus(leaderId, targetObjectId, System.currentTimeMillis() + ttlMs));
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
