package com.livingworlds.botai.director;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * §9.8.1 presence registry (Wi 2.7): which parties are in which zone anchor.
 * Event-updated (enter/leave/heartbeat), in-memory, deliberately ephemeral —
 * it must NOT survive a restart and must NOT feed targeting (anti-scope:
 * L0/L1 never see it; only the spot picker and, later, the director/officer).
 *
 * Honesty rules: readers get a snapshot that is at least {@code intelDelaySec}
 * stale, and records age out after {@code presenceTtlSec} without refresh.
 * Time is injected everywhere so tests never sleep.
 */
public final class PresenceRegistry
{
	private record Entry(long partyKey, int clanId, int size, long atMs)
	{
	}

	private record Event(long partyKey, String anchor, int clanId, int size, long atMs, boolean enter)
	{
	}

	private final List<Event> _events = new CopyOnWriteArrayList<>();
	private final Map<Long, String> _lastAnchorByParty = new ConcurrentHashMap<>();

	/** 48h-soak fix: the event list used to grow forever (748k live Events,
	 * replayed in full by every snapshot call — per bot, per reeval) until the
	 * 4g heap died at hour 3.7. Events older than TTL + intelDelay + slack can
	 * no longer change any snapshot, so they are trimmed in batches. */
	private static final int TRIM_EVERY = 1024;
	private volatile int _lastTrimSize;

	private void append(Event e)
	{
		_events.add(e);
		if ((_events.size() - _lastTrimSize) >= TRIM_EVERY)
		{
			final long horizon = e.atMs() - ((BotAiConfig.PRESENCE_TTL_SEC + BotAiConfig.INTEL_DELAY_SEC + 60) * 1000L);
			_events.removeIf(ev -> ev.atMs() < horizon);
			_lastTrimSize = _events.size();
		}
	}

	/** A party (leader key) arrived at an anchor. */
	public void onZoneEnter(long partyKey, String anchor, int clanId, long nowMs)
	{
		append(new Event(partyKey, anchor, clanId, 1, nowMs, true));
		_lastAnchorByParty.put(partyKey, anchor);
	}

	/** A party left an anchor (migration, disband, death). */
	public void onZoneLeave(long partyKey, String anchor, long nowMs)
	{
		append(new Event(partyKey, anchor, 0, 1, nowMs, false));
		_lastAnchorByParty.remove(partyKey);
	}

	/** Long transitions refresh liveness without a new enter. */
	public void onHeartbeat(long partyKey, String anchor, long nowMs)
	{
		append(new Event(partyKey, anchor, 0, 1, nowMs, true));
		_lastAnchorByParty.put(partyKey, anchor);
	}

	/** The anchor a party was last known at (or null). */
	public String anchorOf(long partyKey)
	{
		return _lastAnchorByParty.get(partyKey);
	}

	/**
	 * A snapshot as a reader may see it: replays events up to
	 * {@code nowMs - intelDelaySec}, drops records older than
	 * {@code presenceTtlSec}. Cheap enough to build per spot re-choice.
	 */
		public Snapshot snapshot(long nowMs)
		{
			final long visibleUntil = nowMs - (BotAiConfig.INTEL_DELAY_SEC * 1000L);
		final long minFreshMs = BotAiConfig.PRESENCE_TTL_SEC * 1000L;
		final Map<Long, String> anchorByParty = new HashMap<>();
		final Map<Long, Long> lastSeen = new HashMap<>();
		for (Event e : _events)
		{
			if (e.atMs() > visibleUntil)
			{
				continue;
			}
			if (e.enter())
			{
				anchorByParty.put(e.partyKey(), e.anchor());
				lastSeen.put(e.partyKey(), e.atMs());
			}
			else
			{
				anchorByParty.remove(e.partyKey());
				lastSeen.remove(e.partyKey());
			}
		}
		final Map<String, Integer> occupancy = new HashMap<>();
		anchorByParty.entrySet().removeIf(e -> {
			final Long seen = lastSeen.get(e.getKey());
			return (seen == null) || ((nowMs - seen) > minFreshMs);
		});
		for (Map.Entry<Long, String> e : anchorByParty.entrySet())
		{
			occupancy.merge(e.getValue(), 1, Integer::sum);
		}
		return new Snapshot(occupancy, anchorByParty, lastSeen, nowMs);
	}

	/** Occupancy by anchor, as of the snapshot's intel delay. */
	public record Snapshot(Map<String, Integer> occupancyByParty, Map<Long, String> anchorByParty, Map<Long, Long> lastSeenByParty, long atMs)
	{
		public Snapshot(Map<String, Integer> occupancy)
		{
			this(occupancy, Map.of(), Map.of(), 0L);
		}

		public int partiesAt(String anchor)
		{
			return occupancyByParty.getOrDefault(anchor, 0);
		}

		public Map<String, Integer> occupancy()
		{
			return occupancyByParty;
		}

		/** Occupancy for the spot picker: own party does not crowd itself out. */
		public Map<String, Integer> occupancyExcept(long partyKey)
		{
			final String own = anchorByParty.get(partyKey);
			if ((own == null) || (occupancyByParty.getOrDefault(own, 0) <= 1))
			{
				return occupancyByParty;
			}
			final Map<String, Integer> out = new HashMap<>(occupancyByParty);
			out.merge(own, -1, Integer::sum);
			return out;
		}
	}
}
