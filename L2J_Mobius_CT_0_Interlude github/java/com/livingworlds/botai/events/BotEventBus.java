package com.livingworlds.botai.events;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * The botai-internal event bus (Wi 1.7): synchronous delivery in the
 * publisher's thread (ticks are few; no buffering needed), per-type fan-out.
 * A throwing subscriber is isolated — the roster lesson: a dead listener must
 * not kill the publisher — and counted in {@link #deliveryErrors()}.
 * Thread-safe: subscribers swap atomically, counters are atomic.
 */
public final class BotEventBus
{
	public static final Consumer<BotEvent> NOOP = e ->
	{
	};

	private final Map<BotEventType, List<Consumer<BotEvent>>> _subscribers = new EnumMap<>(BotEventType.class);
	private final Map<BotEventType, AtomicLong> _counts = new EnumMap<>(BotEventType.class);
	private final AtomicLong _deliveryErrors = new AtomicLong();

	public BotEventBus()
	{
		for (BotEventType t : BotEventType.values())
		{
			_subscribers.put(t, new CopyOnWriteArrayList<>());
			_counts.put(t, new AtomicLong());
		}
	}

	public void subscribe(BotEventType type, Consumer<BotEvent> subscriber)
	{
		if ((type != null) && (subscriber != null))
		{
			_subscribers.get(type).add(subscriber);
		}
	}

	public void publish(BotEvent event)
	{
		if (event == null)
		{
			return;
		}
		_counts.get(event.type()).incrementAndGet();
		for (Consumer<BotEvent> subscriber : _subscribers.get(event.type()))
		{
			try
			{
				subscriber.accept(event);
			}
			catch (Throwable th)
			{
				_deliveryErrors.incrementAndGet();
			}
		}
	}

	/** Total publishes per type so far. */
	public Map<BotEventType, Long> snapshot()
	{
		final Map<BotEventType, Long> snap = new EnumMap<>(BotEventType.class);
		for (Map.Entry<BotEventType, AtomicLong> e : _counts.entrySet())
		{
			snap.put(e.getKey(), e.getValue().get());
		}
		return snap;
	}

	/** How many subscriber invocations threw (observability, Wi 1.8 metrics). */
	public long deliveryErrors()
	{
		return _deliveryErrors.get();
	}

	/** The types with at least one publish — handy for journal checks. */
	public List<BotEventType> activeTypes()
	{
		final List<BotEventType> active = new ArrayList<>();
		for (Map.Entry<BotEventType, AtomicLong> e : _counts.entrySet())
		{
			if (e.getValue().get() > 0)
			{
				active.add(e.getKey());
			}
		}
		return active;
	}
}
