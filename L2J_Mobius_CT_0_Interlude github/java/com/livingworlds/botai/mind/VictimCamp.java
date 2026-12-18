package com.livingworlds.botai.mind;

/**
 * Rotating-killer anti-camp counter (game-free): N deaths at the same anchor
 * within the window trip the migrate verdict, regardless of WHO dealt them —
 * the engine's per-killer camp guard never fires when a crowd takes turns
 * (86 kill-credits from 86 rotating killers on one solo bot, 2026-12-18).
 */
public final class VictimCamp
{
	private final int _threshold;
	private final long _windowMs;
	private String _anchor;
	private long _firstMs;
	private int _count;

	public VictimCamp(int thresholdDeaths, int windowMin)
	{
		_threshold = Math.max(2, thresholdDeaths);
		_windowMs = windowMin * 60_000L;
	}

	/** @return true when the threshold tripped — time to migrate the victim. */
	public boolean strike(String anchor, long nowMs)
	{
		if ((anchor == null) || !anchor.equals(_anchor) || (nowMs - _firstMs) > _windowMs)
		{
			_anchor = anchor;
			_firstMs = nowMs;
			_count = 1;
			return false;
		}
		return ++_count >= _threshold;
	}
}
