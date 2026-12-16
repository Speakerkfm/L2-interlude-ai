package com.livingworlds.botai.layers;

/**
 * One tick's world summary for a hot bot (Wi 1.2): everything the L0 FSM is
 * allowed to know, as plain values — the game-side adapter distills the
 * Player/Party/known-list state into this record so the FSM stays game-free
 * and harness-testable. Hostility itself is a Phase-1.3 concern (L1 legality
 * filter); until then {@code hostileNearby} stays false on the real stand and
 * only the dev-only selftest injector (botAiSelfTest) feeds combat stimuli.
 *
 * Defaults (builder): at peace, healthy, alone, not in town.
 */
	public record CombatStimulus(
	boolean hostileNearby,
	int hostileDistance,
	boolean isArcher,
	boolean isHealer,
	int partyLowestHpPct,
	boolean retreatSignal,
	boolean focusTargetPresent,
	boolean atSafePoint,
	int partyAliveCount,
	int selfHpPct,
	int selfMpPct,
	boolean dead,
	boolean inTown,
	boolean shopDue,
	boolean pursuing,
	/** Wi 2.2: per-bot retreat threshold from aggression; 0 = use config global. */
	int retreatHpPct)
{
	public CombatStimulus
	{
		// Clamp-free by design: malformed values must not crash the FSM; it
		// treats negatives as "far/dead/empty" and caps never matter to it.
	}

	public static Builder builder()
	{
		return new Builder();
	}

	/** Fluent builder; every field defaults to the peaceful/healthy case. */
	public static final class Builder
	{
		private boolean _hostileNearby = false;
		private int _hostileDistance = 9999;
		private boolean _isArcher = false;
		private boolean _isHealer = false;
		private int _partyLowestHpPct = 100;
		private boolean _retreatSignal = false;
		private boolean _focusTargetPresent = false;
		private boolean _atSafePoint = false;
		private int _partyAliveCount = 9;
		private int _selfHpPct = 100;
		private int _selfMpPct = 100;
		private boolean _dead = false;
		private boolean _inTown = false;
		private boolean _shopDue = false;
		private boolean _pursuing = false;
		private int _retreatHpPct = 0;

		public Builder hostileNearby(boolean v)
		{
			_hostileNearby = v;
			return this;
		}

		public Builder hostileDistance(int v)
		{
			_hostileDistance = v;
			return this;
		}

		public Builder isArcher(boolean v)
		{
			_isArcher = v;
			return this;
		}

		public Builder isHealer(boolean v)
		{
			_isHealer = v;
			return this;
		}

		public Builder partyLowestHpPct(int v)
		{
			_partyLowestHpPct = v;
			return this;
		}

		public Builder retreatSignal(boolean v)
		{
			_retreatSignal = v;
			return this;
		}

		public Builder focusTargetPresent(boolean v)
		{
			_focusTargetPresent = v;
			return this;
		}

		public Builder atSafePoint(boolean v)
		{
			_atSafePoint = v;
			return this;
		}

		public Builder partyAliveCount(int v)
		{
			_partyAliveCount = v;
			return this;
		}

		public Builder selfHpPct(int v)
		{
			_selfHpPct = v;
			return this;
		}

		public Builder selfMpPct(int v)
		{
			_selfMpPct = v;
			return this;
		}

		public Builder isDead(boolean v)
		{
			_dead = v;
			return this;
		}

		public Builder inTown(boolean v)
		{
			_inTown = v;
			return this;
		}

		public Builder shopDue(boolean v)
		{
			_shopDue = v;
			return this;
		}

		/** Wi 1.6: the intended target left the knownlist but the chase is on. */
		public Builder pursuing(boolean v)
		{
			_pursuing = v;
			return this;
		}

		public Builder retreatHpPct(int v)
		{
			_retreatHpPct = v;
			return this;
		}

		public CombatStimulus build()
		{
			return new CombatStimulus(_hostileNearby, _hostileDistance, _isArcher, _isHealer, _partyLowestHpPct, _retreatSignal, _focusTargetPresent, _atSafePoint, _partyAliveCount, _selfHpPct, _selfMpPct, _dead, _inTown, _shopDue, _pursuing,
			_retreatHpPct);
		}
	}
}
