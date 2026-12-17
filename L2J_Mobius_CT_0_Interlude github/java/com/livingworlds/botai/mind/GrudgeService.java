package com.livingworlds.botai.mind;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.livingworlds.botai.events.BotEvent;
import com.livingworlds.botai.events.BotEventType;
import com.livingworlds.botai.persistence.BotGrudge;
import com.livingworlds.botai.persistence.GrudgeDao;

/**
 * Grudge bookkeeping (Wi 2.3, §6.2): DEATH events become grudges, the L1 scan
 * asks for open severity per (victim, killer). Cache is lazy per victim and
 * refreshes when a new grudge lands; decay is a column deadline the reader
 * side interprets (expired rows stop counting and get settled in passing).
 */
public class GrudgeService
{
	private final GrudgeDao _dao;
	private final Map<Integer, Map<Integer, Integer>> _open = new ConcurrentHashMap<>();
	private final Map<Integer, Long> _loadedAt = new ConcurrentHashMap<>();
	/** Grudges are slow: settle/decay must propagate, but not on every scan. */
	private static final long CACHE_TTL_MS = 60_000L;

	public GrudgeService(GrudgeDao dao)
	{
		_dao = dao;
	}

	/** Open, unexpired severity against killerId from victimId's viewpoint. */
	public int openSeverityFor(int victimId, int killerId)
	{
		final Long at = _loadedAt.get(victimId);
		if ((at == null) || ((System.currentTimeMillis() - at) > CACHE_TTL_MS))
		{
			_open.put(victimId, load(victimId));
			_loadedAt.put(victimId, System.currentTimeMillis());
		}
		return _open.getOrDefault(victimId, Map.of()).getOrDefault(killerId, 0);
	}

	/** Event hook (Wi 1.7 bus): a bot death spawns or escalates a grudge. */
	public void onEvent(BotEvent e)
	{
		if ((e.type() != BotEventType.DEATH) || (e.targetId() == 0))
		{
			return;
		}
		// DEATH semantics: botId = victim, targetId = killer, meta > 0 = group kill.
		onBotDeath((int) e.botId(), e.targetId(), false, "field", e.meta() > 0);
	}

	/** DEATH semantics: botId = the victim, targetId = the killer, meta = group-kill flag. */
	public void onBotDeath(int victimId, long killerId, boolean killerIsPc, String spot, boolean groupKill)
	{
		onBotDeath(victimId, killerId, killerIsPc, spot, groupKill, 0);
	}

	/**
	 * Wi 2.4 (§8.6): a kill by a red-handed attacker (killer karma &gt; 0)
	 * weighs +2 — serial PK parties reach the Phase 3 WAR_REVIEW point faster.
	 */
	public void onBotDeath(int victimId, long killerId, boolean killerIsPc, String spot, boolean groupKill, int killerKarma)
	{
		onBotDeath(victimId, killerId, killerIsPc, spot, groupKill, killerKarma, 1);
	}

	/**
	 * Wi 4.6 (§9.4): vendetta weight — a faction kill on a faction anchor
	 * records severity boosted by {@code extraSeverity}.
	 */
	public void onBotDeath(int victimId, long killerId, boolean killerIsPc, String spot, boolean groupKill, int killerKarma, int extraSeverity)
	{
		int severity = groupKill ? 2 : 1;
		if (killerKarma > 0)
		{
			severity += 2;
		}
		severity += Math.max(0, extraSeverity);
		try
		{
			_dao.add(victimId, (int) killerId, killerIsPc, spot, severity);
			_open.remove(victimId); // reload on next query
			_loadedAt.remove(victimId);
		}
		catch (Throwable t)
		{
			// The DB being down must not break the kill path.
		}
	}

	/** Drop the cached view (revenge success, settle, admin). */
	public void invalidate(int victimId)
	{
		_open.remove(victimId);
		_loadedAt.remove(victimId);
	}

	private Map<Integer, Integer> load(int victimId)
	{
		final Map<Integer, Integer> out = new ConcurrentHashMap<>();
		try
		{
			final long now = System.currentTimeMillis();
			for (BotGrudge g : _dao.openFor(victimId))
			{
				if (!g.expired(java.time.Instant.ofEpochMilli(now)))
				{
					out.merge(g.killerId(), g.severity(), Integer::sum);
				}
			}
		}
		catch (Throwable t)
		{
			// empty map = no grudges known; fine
		}
		return out;
	}
}
