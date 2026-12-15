/*
 * Wi [PHASE-1.7] event-bus acceptance harness (spec docs/specs/phase-1/event-bus.md AC2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Delivery by type, in-thread ordering, subscriber isolation (the roster
 * lesson: a throwing subscriber must not kill the bus), counter snapshots,
 * no-subscriber no-op, concurrent publishes, JSON line format.
 */
public class EventBusTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	public static void main(String[] args) throws Exception
	{
		final var bus = new com.livingworlds.botai.events.BotEventBus();

		// delivery filtered by type, in order
		final java.util.List<String> got = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		bus.subscribe(com.livingworlds.botai.events.BotEventType.RETREAT, e -> got.add("R" + e.botId()));
		bus.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.DEATH, 1, 0, 0));
		bus.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.RETREAT, 2, 0, 0));
		bus.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.RETREAT, 3, 0, 0));
		check("filtered", got.size() == 2 && got.get(0).equals("R2") && got.get(1).equals("R3"), "only RETREAT delivered, in order: " + got);

		// throwing subscriber is isolated; the healthy one still receives
		final java.util.List<Integer> healthy = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
		bus.subscribe(com.livingworlds.botai.events.BotEventType.REGROUP, e ->
		{
			throw new IllegalStateException("boom");
		});
		bus.subscribe(com.livingworlds.botai.events.BotEventType.REGROUP, e -> healthy.add((int) e.botId()));
		bus.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.REGROUP, 7, 0, 0));
		check("isolation", healthy.size() == 1 && bus.deliveryErrors() == 1, "healthy got it, errors counted: healthy=" + healthy.size() + " errors=" + bus.deliveryErrors());

		// counters snapshot
		var snap = bus.snapshot();
		check("counters", snap.get(com.livingworlds.botai.events.BotEventType.RETREAT) == 2L && snap.get(com.livingworlds.botai.events.BotEventType.DEATH) == 1L && snap.get(com.livingworlds.botai.events.BotEventType.REGROUP) == 1L, "per-type counts: " + snap);

		// no subscribers: no-op, no throw
		bus.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.POTION, 9, 0, 0));
		check("no-subscriber", true, "");

		// concurrent publishes: no lost counts
		final var bus2 = new com.livingworlds.botai.events.BotEventBus();
		final int perThread = 20_000;
		final Thread t1 = new Thread(() ->
		{
			for (int i = 0; i < perThread; i++)
			{
				bus2.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.TARGET_SWITCH, i, 0, 0));
			}
		});
		final Thread t2 = new Thread(() ->
		{
			for (int i = 0; i < perThread; i++)
			{
				bus2.publish(new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.PURSUE_START, i, 0, 0));
			}
		});
		t1.start();
		t2.start();
		t1.join();
		t2.join();
		var snap2 = bus2.snapshot();
		check("concurrent", (snap2.get(com.livingworlds.botai.events.BotEventType.TARGET_SWITCH) == perThread) && (snap2.get(com.livingworlds.botai.events.BotEventType.PURSUE_START) == perThread), "no lost events: " + snap2);

		// JSON line format
		final var ev = new com.livingworlds.botai.events.BotEvent(com.livingworlds.botai.events.BotEventType.FOCUS_CHANGE, 42, 1234L, 0.75);
		final String json = ev.toJson();
		check("json", json.contains("\"type\":\"FOCUS_CHANGE\"") && json.contains("\"botId\":42") && json.contains("\"targetId\":1234") && json.contains("\"meta\":0.75") && json.startsWith("{") && json.endsWith("}"), "json line: " + json);

		System.out.println(_failures == 0 ? "EventBusTest OK (0 failures)" : "EventBusTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
