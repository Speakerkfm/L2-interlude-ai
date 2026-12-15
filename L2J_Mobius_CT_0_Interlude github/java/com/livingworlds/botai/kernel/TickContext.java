package com.livingworlds.botai.kernel;

/**
 * What a tick knows about itself (passed by BehaviorKernel).
 */
public final class TickContext
{
	private final String _layer;
	private final long _periodMs;
	private final long _budgetMs;

	public TickContext(String layer, long periodMs, long budgetMs)
	{
		_layer = layer;
		_periodMs = periodMs;
		_budgetMs = budgetMs;
	}

	public String layer()
	{
		return _layer;
	}

	public long periodMs()
	{
		return _periodMs;
	}

	public long budgetMs()
	{
		return _budgetMs;
	}
}
