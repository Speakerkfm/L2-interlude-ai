package com.livingworlds.botai.events;

/**
 * One thing that happened to one bot (Wi 1.7): type, who, the other actor
 * (target, 0 when none), one free numeric slot, and the capture time.
 * Plain data so the bus stays game-free; {@link #toJson()} formats the
 * journal line. The four-arg constructor stamps "now" — the common path.
 */
public record BotEvent(BotEventType type, long botId, long targetId, double meta, String note, long atMs)
{
	public BotEvent
	{
		if (atMs == 0)
		{
			atMs = System.currentTimeMillis();
		}
		if (note == null)
		{
			note = "";
		}
	}

	public BotEvent(BotEventType type, long botId, long targetId, double meta)
	{
		this(type, botId, targetId, meta, "", 0L);
	}

	/** 48h-soak feedback: zone/kill events carry a human payload (anchor
	 * name, victim flag state) so the dashboards stop showing bare keys. */
	public BotEvent(BotEventType type, long botId, long targetId, double meta, String note)
	{
		this(type, botId, targetId, meta, note, 0L);
	}

	/** One jsonl line; no external dependency — flat fields, fixed order. */
	public String toJson()
	{
		return "{\"ts\":" + atMs + ",\"type\":\"" + type + "\",\"botId\":" + botId + ",\"targetId\":" + targetId + ",\"meta\":" + meta + (note.isEmpty() ? "" : ",\"note\":\"" + note.replace("\\", "\\\\").replace("\"", "'") + "\"") + "}";
	}
}
