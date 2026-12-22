package com.livingworlds.botai.social;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.livingworlds.botai.config.BotAiConfig;
import com.livingworlds.botai.persistence.WarChestDao;

/**
 * Wi 4.7 (§8.5): mercenary contracts. A clan publishes a hire (reward = a
 * share of its war chest); a real player joins via the voice command; the
 * payout comes from the chest when the contract settles. Contracts are
 * in-memory (stand-volatile); the chest is persistent.
 */
public final class MercService
{
	public static final class Contract
	{
		public final long id;
		public final int clanId;
		public final String clanName;
		public final long reward;
		public final long expiresAtMs;

		Contract(long id, int clanId, String clanName, long reward, long expiresAtMs)
		{
			this.id = id;
			this.clanId = clanId;
			this.clanName = clanName;
			this.reward = reward;
			this.expiresAtMs = expiresAtMs;
		}
	}

	private final WarChestDao _chest;
	private final Map<Long, Contract> _contracts = new ConcurrentHashMap<>();
	private long _nextId = 1;

	public MercService(WarChestDao chest)
	{
		_chest = chest;
	}

	/** The chest a contract draws from (clan's own). */
	public long chestOf(int clanId)
	{
		return _chest.balance(clanId);
	}

	/** Anti-abuse chest priming for the dev stand. */
	public void primeChest(int clanId, long adena)
	{
		_chest.add(clanId, adena);
	}

	/**
	 * Publish a hire: reward is a share of the clan's chest, capped by
	 * {@code mercRewardShare}. Returns the contract or null when the chest
	 * is too thin (§8.5: reward ≤ доли казны).
	 */
	public Contract publish(int clanId, String clanName, long nowMs)
	{
		final long chest = _chest.balance(clanId);
		final long reward = (long) (chest * BotAiConfig.MERC_REWARD_SHARE_MAX);
		if (reward < BotAiConfig.MERC_REWARD_MIN)
		{
			return null;
		}
		final Contract c = new Contract(_nextId++, clanId, clanName, reward, nowMs + BotAiConfig.MERC_CONTRACT_TTL_MIN * 60_000L);
		_contracts.put(c.id, c);
		return c;
	}

	/** Newest live contract (what a joining player sees). */
	public Contract newest(long nowMs)
	{
		Contract best = null;
		for (Contract c : _contracts.values())
		{
			if ((c.expiresAtMs > nowMs) && ((best == null) || (c.id > best.id)))
			{
				best = c;
			}
		}
		return best;
	}

	/**
	 * Join: the player is marked against the contract; the join is refused
	 * once the daily cap is reached (§8.5 анти-абьюз).
	 */
	public boolean join(Contract c, long playerObjectId, long nowMs)
	{
		final String day = Long.toString(nowMs / 86_400_000L);
		final String key = day + ":" + c.id + ":" + playerObjectId;
		// §10 map-growth: a day-prefixed key from a past day can never match
		// again — prune them in passing once the map grows past a page.
		if (_joinsToday.size() > JOINS_PRUNE_THRESHOLD)
		{
			_joinsToday.keySet().removeIf(k -> !k.startsWith(day + ":"));
		}
		final int joins = _joinsToday.getOrDefault(key, 0);
		if (joins >= BotAiConfig.MERC_MAX_JOINS_PER_DAY)
		{
			return false;
		}
		_joinsToday.put(key, joins + 1);
		_joined.computeIfAbsent(c.id, k -> ConcurrentHashMap.newKeySet()).add(playerObjectId);
		return true;
	}

	/** Player objectIds joined to the contract (for the payout pass). */
	public java.util.List<Long> joinedPlayers(Contract c)
	{
		final java.util.List<Long> out = new java.util.ArrayList<>(_joined.getOrDefault(c.id, java.util.Set.of()));
		return out;
	}

	public int joinedCount(long contractId)
	{
		return _joined.getOrDefault(contractId, java.util.Set.of()).size();
	}

	/**
	 * Settle: pay every joined mercenary from the clan chest. Returns the
	 * total paid (0 when the chest ran dry — §8.5: выплата из казны).
	 */
	public long settle(Contract c)
	{
		long paid = 0;
		for (Long merc : _joined.getOrDefault(c.id, java.util.Set.of()))
		{
			if (_chest.deduct(c.clanId, c.reward) >= 0)
			{
				paid += c.reward;
			}
		}
		_joined.remove(c.id);
		_contracts.remove(c.id);
		return paid;
	}

	private final Map<String, Integer> _joinsToday = new ConcurrentHashMap<>();
	/** §10: past-day keys prune in passing once the map crosses this. */
	private static final int JOINS_PRUNE_THRESHOLD = 512;
	private final Map<Long, java.util.Set<Long>> _joined = new ConcurrentHashMap<>();
}
