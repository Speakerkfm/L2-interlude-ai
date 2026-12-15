package com.livingworlds.botai.persistence;

import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory profile cache in front of {@link BotProfileDao} (Wi 2.1): the tick
 * path never touches the DB — profiles load lazily on first attach, dirty
 * values flush on demand (callers decide the cadence; the bootstrap hooks the
 * flush to its existing 30 s export timer).
 *
 * Seeding: bots without a row get deterministic traits from a PRNG keyed by
 * botId, so a re-materialized bot wakes up with the SAME personality (§6.1,
 * Phase 2 DoD "persists across restarts").
 */
public class ProfileService
{
	private final BotProfileDao _dao;
	private final Map<Integer, BotProfile> _cache = new ConcurrentHashMap<>();

	public ProfileService(BotProfileDao dao)
	{
		_dao = dao;
	}

	/** Loaded-or-seeded profile; never null. */
	public BotProfile profileOf(int botId, String botName)
	{
		return _cache.computeIfAbsent(botId, id -> {
			final BotProfile stored = _dao.find(id);
			return stored != null ? stored : seed(id, botName);
		});
	}

	/** Force-write the cached value (dirty-flush entry point). */
	public void flush(int botId)
	{
		final BotProfile p = _cache.get(botId);
		if (p != null)
		{
			_dao.upsert(p);
		}
	}

	/** Replace a cached profile and persist it immediately. */
	public void update(BotProfile p)
	{
		_cache.put(p.botId(), p);
		_dao.upsert(p);
	}

	public int cachedCount()
	{
		return _cache.size();
	}

	/**
	 * Deterministic seed: traits in [0.2, 0.8] — no cartoon extremes on
	 * first generation; spread comes later from play (Wi 2.2+).
	 */
	private BotProfile seed(int botId, String botName)
	{
		final Random rnd = new Random(botId * 1_000_003L);
		final float ag = trait(rnd), lo = trait(rnd), gr = trait(rnd), di = trait(rnd), ri = trait(rnd), ch = trait(rnd), am = trait(rnd);
		// Ambition doubles as leadership propensity until the clan layer exists.
		final boolean leader = am > 0.65f;
		final BotProfile p = new BotProfile(botId, botName == null ? ("bot-" + botId) : botName, ag, lo, gr, di, ri, ch, am, leader);
		_dao.upsert(p);
		return p;
	}

	private static float trait(Random rnd)
	{
		return 0.2f + (rnd.nextFloat() * 0.6f);
	}
}
