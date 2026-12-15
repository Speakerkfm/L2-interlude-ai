package com.livingworlds.botai.events;

/**
 * One thing that happened to one bot (Wi 1.7): type, who, the other actor
 * (target, 0 when none), one free numeric slot, and the capture time.
 * Plain data so the bus stays game-free; {@link #toJson()} formats the
 * journal line. The four-arg constructor stamps "now" — the common path.
 */
public record BotEvent(BotEventType type, long botId, long targetId, double meta, long atMs)
{
	public BotEvent
	{
		if (atMs == 0)
		{
			atMs = System.currentTimeMillis();
		}
	}

	public BotEvent(BotEventType type, long botId, long targetId, double meta)
	{
		this(type, botId, targetId, meta, 0L);
	}

	/** One jsonl line; no external dependency — flat fields, fixed order. */
	public String toJson()
	{
		return "{\"ts\":" + atMs + ",\"type\":\"" + type + "\",\"botId\":" + botId + ",\"targetId\":" + targetId + ",\"meta\":" + meta + "}";
	}
}
