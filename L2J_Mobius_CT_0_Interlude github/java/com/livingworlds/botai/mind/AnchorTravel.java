package com.livingworlds.botai.mind;

/**
 * R3 (2026-12-22): the anchor-travel safety state machine, extracted from
 * LivingBotAdapter.driveGoal. Wi 2.9 stuck detection (two no-move strikes on a
 * 3s cadence; combat never accrues - a fighting bot stands by design), M12
 * (a bot AT its anchor idles by choice), D5 (a fresh repick needs its walk
 * window), M30 (a third stuck-repick in 10 minutes = the ladder feeds on
 * itself - arrive directly), Wi 5.6 s2 (credit the learned escape vector once
 * the bot really leaves the wedge cell, 90s window). Pinned by
 * AnchorTravelTest.
 */
public final class AnchorTravel
{
	public enum Stuck
	{
		NONE,
		STRIKE
	}

	public enum Escape
	{
		WAIT,
		CREDIT,
		EXPIRE
	}

	private int _strikes;
	private int[] _lastPos;
	private long _checkMs;
	private long _failRepickMs;
	private long _stormStartMs;
	private int _stormCount;
	private int[] _escVec;
	private long _escAt;
	private int _escX;
	private int _escY;

	public boolean checkDue(long now)
	{
		return (now - _checkMs) >= 3000L;
	}

	/**
	 * One travel check. Combat resets everything (the 4h run benched all 79
	 * anchors by reading farm idles as stuck). A no-move sample within 1000
	 * units of the anchor is a farm pause, not a wedge (M12); the second
	 * mid-journey strike is returned to the caller, which rescues and then
	 * calls {@link #clear()}.
	 */
	public Stuck check(long now, int x, int y, boolean inCombat, int anchorDist)
	{
		if (inCombat)
		{
			_strikes = 0;
			_lastPos = null;
			_checkMs = now;
			return Stuck.NONE;
		}
		if ((now - _checkMs) < 3000L)
		{
			return Stuck.NONE;
		}
		_checkMs = now;
		if ((_lastPos != null) && (Math.abs(x - _lastPos[0]) + Math.abs(y - _lastPos[1]) < 150))
		{
			if (anchorDist <= 1000)
			{
				_strikes = 0;
				_lastPos = null;
				return Stuck.NONE;
			}
			if (++_strikes >= 2)
			{
				return Stuck.STRIKE;
			}
		}
		else
		{
			_strikes = 0;
		}
		_lastPos = new int[]
		{
			x, y
		};
		return Stuck.NONE;
	}

	/** After a rescue (GK, repick): clean slate for the next leg. */
	public void clear()
	{
		_strikes = 0;
		_lastPos = null;
	}

	/** D5: a fresh repick needs its walk window - without this the handler re-fired every 500ms (104/min). */
	public boolean repickAllowed(long now)
	{
		return (now - _failRepickMs) >= 5000L;
	}

	public void noteRepick(long now)
	{
		_failRepickMs = now;
	}

	/**
	 * M30 stuck storm: the third stuck-repick inside 10 minutes means the
	 * relaxation ladder is feeding on itself - arrive directly. True resets
	 * the storm bookkeeping.
	 */
	public boolean stormArrival(long now)
	{
		if ((now - _stormStartMs) > 600_000L)
		{
			_stormStartMs = now;
			_stormCount = 1;
			return false;
		}
		if (++_stormCount >= 3)
		{
			_stormCount = 0;
			_stormStartMs = 0L;
			return true;
		}
		return false;
	}

	/** The escape attempt left cell (gx,gy) on vector (vx,vy); x,y is the pre-jump position. */
	public void noteEscape(int gx, int gy, int vx, int vy, long now, int x, int y)
	{
		_escVec = new int[]
		{
			gx, gy, vx, vy
		};
		_escAt = now;
		_escX = x;
		_escY = y;
	}

	/**
	 * Wi 5.6 s2: the escape vector earns its credit only when the bot really
	 * moved away from the wedge point (>200 units within the 90s window).
	 * CREDIT consumes the vector; EXPIRE drops it silently.
	 */
	public Escape escapeCheck(long now, int x, int y)
	{
		if (_escVec == null)
		{
			return Escape.WAIT;
		}
		if ((now - _escAt) > 90_000L)
		{
			_escVec = null;
			return Escape.EXPIRE;
		}
		if ((Math.abs(x - _escX) + Math.abs(y - _escY)) > 200)
		{
			return Escape.CREDIT;
		}
		return Escape.WAIT;
	}

	public int[] escapeVector()
	{
		return _escVec == null ? null : _escVec.clone();
	}

	public void escapeCredited()
	{
		_escVec = null;
	}
}
