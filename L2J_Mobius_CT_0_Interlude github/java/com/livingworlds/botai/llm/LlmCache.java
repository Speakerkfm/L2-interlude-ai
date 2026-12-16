package com.livingworlds.botai.llm;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Wi 3.1: answer cache keyed by SHA-256(system+persona+brief), TTL §7.6.
 * Cap-bounded; the eldest entries age out by TTL sweep on write.
 */
public final class LlmCache
{
	private static final class Entry
	{
		final LlmReply reply;
		final long atMs;

		Entry(LlmReply reply, long atMs)
		{
			this.reply = reply;
			this.atMs = atMs;
		}
	}

	private final Map<String, Entry> _map = new ConcurrentHashMap<>();
	private final long _ttlMs;
	private final int _cap;

	public LlmCache(long ttlMs, int cap)
	{
		_ttlMs = ttlMs;
		_cap = Math.max(16, cap);
	}

	public static String keyOf(String system, String persona, String brief)
	{
		try
		{
			final MessageDigest md = MessageDigest.getInstance("SHA-256");
			md.update((system + "\u0001" + persona + "\u0002" + brief).getBytes(StandardCharsets.UTF_8));
			final byte[] d = md.digest();
			final StringBuilder sb = new StringBuilder(64);
			for (int i = 0; i < d.length; i++)
			{
				sb.append(Character.forDigit((d[i] >> 4) & 0xF, 16)).append(Character.forDigit(d[i] & 0xF, 16));
			}
			return sb.toString();
		}
		catch (Exception e)
		{
			// SHA-256 is guaranteed by the platform; never break a call over a key
			return String.valueOf((system + persona + brief).hashCode());
		}
	}

	public LlmReply get(String key, long nowMs)
	{
		final Entry e = _map.get(key);
		if (e == null)
		{
			return null;
		}
		if ((nowMs - e.atMs) >= _ttlMs)
		{
			_map.remove(key, e);
			return null;
		}
		return e.reply;
	}

	public void put(String key, LlmReply reply, long nowMs)
	{
		if (_map.size() >= _cap)
		{
			// TTL sweep is enough at this scale: council prompts are few per minute
			_map.entrySet().removeIf(en -> (nowMs - en.getValue().atMs) >= _ttlMs);
			if (_map.size() >= _cap)
			{
				_map.clear(); // hard cap; a cold cache is cheap, an unbounded one is not
			}
		}
		_map.put(key, new Entry(reply, nowMs));
	}
}
