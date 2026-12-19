package com.livingworlds.botai.social;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 4.1 (§9.1): anchor claims. A party farming an anchor for
 * {@code spotClaimMinutes} holds the claim; strangers on a claimed anchor
 * contest it once the density gate passes. Game-free: the caller injects
 * wall-clock ms and presence snapshots.
 */
public final class SpotClaims
{
	public record Claim(String anchorKey, long partyKey, int level, int size, long claimedAtMs, long lastActiveMs)
	{
		/** Claim is live while the party kept touching it inside the TTL window. */
		public boolean live(long nowMs, long ttlMs)
		{
			return nowMs - lastActiveMs <= ttlMs;
		}
	}

	/** Ultimatum bookkeeping key: anchor + both parties (order-insensitive). */
	private record Pair(String anchor, long a, long b)
	{
		Pair(String anchor, long a, long b)
		{
			this.anchor = anchor;
			this.a = Math.min(a, b);
			this.b = Math.max(a, b);
		}
	}

	private final Map<String, Claim> _claims = new ConcurrentHashMap<>();
	private final Map<Pair, Long> _lastUltimatum = new ConcurrentHashMap<>();

	/** Create or refresh the claiming party's hold on an anchor. */
	public void touch(String anchorKey, long partyKey, int level, int size, long nowMs)
	{
		final Claim prev = _claims.get(anchorKey);
		if (prev != null && prev.partyKey() != partyKey && prev.live(nowMs, ttlMs()))
		{
			return; // somebody else holds a live claim; contest, do not overwrite
		}
		_claims.put(anchorKey, new Claim(anchorKey, partyKey, level, size, prev != null && prev.partyKey() == partyKey ? prev.claimedAtMs() : nowMs, nowMs));
	}

	/** Active claim on the anchor or {@code null} when expired/absent. */
	public Claim claimOf(String anchorKey, long nowMs)
	{
		final Claim c = _claims.get(anchorKey);
		return c != null && c.live(nowMs, ttlMs()) ? c : null;
	}

	/** M33: party keys currently holding a live farm-spot claim. */
	public java.util.Set<Long> holderParties(long nowMs)
	{
		final java.util.Set<Long> out = new java.util.HashSet<>();
		for (Claim c : _claims.values())
		{
			if (c.live(nowMs, ttlMs()))
			{
				out.add(Long.valueOf(c.partyKey()));
			}
		}
		return out;
	}

	public boolean isOwner(String anchorKey, long partyKey, long nowMs)
	{
		final Claim c = claimOf(anchorKey, nowMs);
		return c != null && c.partyKey() == partyKey;
	}

	/**
	 * Density gate: a live claim exists and enough stranger parties are on the
	 * anchor ({@code spotContestDensity}).
	 */
	public boolean shouldContest(String anchorKey, long ownerPartyKey, int strangerParties, long nowMs)
	{
		return claimOf(anchorKey, nowMs) != null && strangerParties >= BotAiConfig.SPOT_CONTEST_DENSITY;
	}

	/**
	 * Ultimatum admission: one per (anchor, party pair) inside
	 * {@code spotUltimatumCooldownSec}; records the attempt either way.
	 */
	public boolean openUltimatum(String anchorKey, long partyA, long partyB, long nowMs)
	{
		final Pair p = new Pair(anchorKey, partyA, partyB);
		final Long last = _lastUltimatum.get(p);
		if (last != null && nowMs - last < BotAiConfig.SPOT_ULTIMATUM_COOLDOWN_SEC * 1000L)
		{
			return false;
		}
		_lastUltimatum.put(p, nowMs);
		return true;
	}

	private static long ttlMs()
	{
		return BotAiConfig.SPOT_CLAIM_MINUTES * 60_000L;
	}
}
