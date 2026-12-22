package com.livingworlds.botai.mind;

import java.util.List;

import com.livingworlds.botai.director.RbPlan;

/**
 * R3 (2026-12-22): the boss-march watchdog, extracted from
 * LivingBotAdapter.driveGoal (cognitive complexity 327) as a game-free state
 * machine. The adapter feeds facts (live distance, straight-line pathability,
 * position); this class tracks progress and decides. Episodes pinned by
 * HuntMarchTest: M10 (chunked travel into water/cliffs), M21/M22a (full-leg
 * A* re-issue cadence), M25 (orbit detector - coordinates move, radius does
 * not), M14/M17 (landing cells).
 */
public final class HuntMarch
{
	public enum Verdict
	{
		WALK_ON,
		GK_JUMP
	}

	private int _bestDist = Integer.MAX_VALUE;
	private long _bestDistMs;
	private int _strikes;
	private int[] _lastPos;
	private long _lastCheckMs;
	private long _lastGkMs;
	private int[] _lastLeg;
	private long _lastLegMs;

	/** The watchdog runs on a 3-second cadence, like the pre-R3 block. */
	public boolean watchdogDue(long now)
	{
		return (now - _lastCheckMs) >= 3000L;
	}

	/**
	 * One watchdog tick. Best-distance progress first (M25), then the
	 * no-move strike (M10), then the compound GK-jump verdict: two stalled
	 * checks, or no foot path beyond the A*-lie zone (M21), or a stale best
	 * distance - all gated by the 60s GK cooldown. State resets on the jump,
	 * exactly like the original.
	 */
	public Verdict watchdog(long now, int rbDist, boolean pathable, int x, int y)
	{
		_lastCheckMs = now;
		if ((rbDist < (_bestDist - 200)) || (_bestDist == Integer.MAX_VALUE))
		{
			_bestDist = rbDist;
			_bestDistMs = now;
		}
		final boolean stalled = (_lastPos != null) && (Math.abs(x - _lastPos[0]) + Math.abs(y - _lastPos[1]) < 150);
		_lastPos = new int[]
		{
			x, y
		};
		_strikes = stalled ? _strikes + 1 : 0;
		if (((_strikes >= 2) || (!pathable && (rbDist > 10_000)) || RbPlan.distanceProgressStale(now - _bestDistMs, rbDist, 1500)) && ((now - _lastGkMs) > 60_000L))
		{
			_lastGkMs = now;
			reset();
			return Verdict.GK_JUMP;
		}
		return Verdict.WALK_ON;
	}

	/**
	 * M21 (Queen Ant lesson): the last 10k go to the engine's A* as ONE
	 * full-leg MOVE_TO. M22a: re-issue at most every 10s while standing -
	 * restarting the A* every tick meant it never yielded a path (Belras sat
	 * 6718 units out for 241s) - unless the boss moved (>=500 units).
	 */
	public boolean fullLegDue(long now, int huntX, int huntY, int huntZ, boolean moving)
	{
		final boolean sameLeg = (_lastLeg != null) && (Math.abs(_lastLeg[0] - huntX) + Math.abs(_lastLeg[1] - huntY) < 500);
		if (!sameLeg || (!moving && ((now - _lastLegMs) > 10_000L)))
		{
			_lastLeg = new int[]
			{
				huntX, huntY, huntZ
			};
			_lastLegMs = now;
			return true;
		}
		return false;
	}

	/** Full reset after a GK jump: the next march starts with a clean slate. */
	public void reset()
	{
		_strikes = 0;
		_lastPos = null;
		_bestDist = Integer.MAX_VALUE;
		_bestDistMs = 0L;
	}

	/**
	 * M14/M17: an EPIC's own cell can sit inside an instance-zone room (the
	 * engine silently bounces the teleport) - approach via the nearest farm
	 * anchor, tower interiors are walkable.
	 */
	public static Anchor nearestAnchor(List<Anchor> anchors, int x, int y)
	{
		Anchor near = null;
		int best = Integer.MAX_VALUE;
		for (Anchor a : anchors)
		{
			final int dd = Math.abs(a.x() - x) + Math.abs(a.y() - y);
			if (dd < best)
			{
				best = dd;
				near = a;
			}
		}
		return near;
	}
}
