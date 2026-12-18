package com.livingworlds.botai.layers;

/**
 * Plain facts about one candidate target (Wi 1.3): everything the §4.3
 * utility function may look at, already distilled game-side from the
 * knownlist scan, so scoring stays game-free and harness-testable.
 * All quantity fields use engine units: level/gearTier raw, distance in
 * world units, hpPct in 0..100.
 */
public record TargetFacts(
	long targetId,
	int level,
	int gearTier,
	double classWeight,
	int distance,
	int hpPct,
	HostilityReason hostility,
	boolean grudge,
	boolean focus,
	boolean called)
{
	public static Builder builder()
	{
		return new Builder();
	}

	/** Fluent builder; defaults are a mid-level, mid-range, legal-but-plain target. */
	public static final class Builder
	{
		private long _targetId = 0;
		private int _level = 40;
		private int _gearTier = 2;
		private double _classWeight = 0.5;
		private int _distance = 500;
		private int _hpPct = 80;
		private HostilityReason _hostility = HostilityReason.FLAGGED_PK;
		private boolean _grudge = false;
		private boolean _focus = false;
		private boolean _called = false;

		public Builder targetId(long v)
		{
			_targetId = v;
			return this;
		}

		public Builder level(int v)
		{
			_level = v;
			return this;
		}

		public Builder gearTier(int v)
		{
			_gearTier = v;
			return this;
		}

		public Builder classWeight(double v)
		{
			_classWeight = v;
			return this;
		}

		public Builder distance(int v)
		{
			_distance = v;
			return this;
		}

		public Builder hpPct(int v)
		{
			_hpPct = v;
			return this;
		}

		public Builder hostility(HostilityReason v)
		{
			_hostility = v;
			return this;
		}

		public Builder grudge(boolean v)
		{
			_grudge = v;
			return this;
		}

		public Builder focus(boolean v)
		{
			_focus = v;
			return this;
		}

		public Builder called(boolean v)
		{
			_called = v;
			return this;
		}

		public TargetFacts build()
		{
			return new TargetFacts(_targetId, _level, _gearTier, _classWeight, _distance, _hpPct, _hostility, _grudge, _focus, _called);
		}
	}
}
