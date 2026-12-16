package com.livingworlds.botai.llm;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Wi 3.1: daily token budget (§7.6): 80% warns, 100% degrades to fallback.
 * Resets at UTC midnight. Thread-safe; accounting happens on completion.
 */
public final class TokenBudget
{
	private final long _cap;
	private final AtomicLong _spent = new AtomicLong();
	private volatile long _dayFloor = dayFloor(System.currentTimeMillis());

	public TokenBudget(long cap)
	{
		_cap = cap;
	}

	private static long dayFloor(long ms)
	{
		return (ms / 86_400_000L) * 86_400_000L;
	}

	public boolean warnLevel()
	{
		roll();
		return _spent.get() >= (_cap * 4) / 5;
	}

	public boolean exhausted()
	{
		roll();
		return _spent.get() >= _cap;
	}

	public void spend(int tokens)
	{
		roll();
		_spent.addAndGet(Math.max(0, tokens));
	}

	public long spent()
	{
		roll();
		return _spent.get();
	}

	/** Test hook: burn the whole budget. */
	void burnAll()
	{
		roll();
		_spent.set(_cap);
	}

	private synchronized void roll()
	{
		final long now = System.currentTimeMillis();
		final long floor = dayFloor(now);
		if (floor > _dayFloor)
		{
			_spent.set(0);
			_dayFloor = floor;
		}
	}
}
