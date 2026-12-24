/*
 * SP-4/T-35 acceptance harness: the spectator Spotlight channel. A "shout" list
 * from LivingPopulation-requests.json must reach a hot bot's mouth or expire
 * audibly — never vanish silently. Contract: sanitize, queue, deliver, wait
 * N passes for a cold bot, expire with a decisions ack.
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 */
public class LivingSpotlightTest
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

	private static org.l2jmobius.gameserver.livingpop.ColdBot bot(long id, String name)
	{
		final org.l2jmobius.gameserver.livingpop.ColdBot bot = new org.l2jmobius.gameserver.livingpop.ColdBot();
		bot.setId(id);
		bot.setName(name);
		return bot;
	}

	private static java.util.Map<String, Object> shout(Object id, Object name, Object text)
	{
		final java.util.Map<String, Object> entry = new java.util.HashMap<>();
		entry.put("id", id);
		entry.put("name", name);
		entry.put("text", text);
		return entry;
	}

	private static String lastDecision(org.l2jmobius.gameserver.livingpop.ColdBot bot)
	{
		final java.util.List<org.l2jmobius.gameserver.livingpop.DecisionLog.Entry> log = bot.getDecisions().newestFirst();
		return log.isEmpty() ? "" : log.get(0).text();
	}

	public static void main(String[] args)
	{
		final org.l2jmobius.gameserver.livingpop.LivingSpotlight spot = new org.l2jmobius.gameserver.livingpop.LivingSpotlight();
		final org.l2jmobius.gameserver.livingpop.ColdBot hero = bot(7, "Hero");
		final java.util.Map<Long, org.l2jmobius.gameserver.livingpop.ColdBot> world = new java.util.HashMap<>();
		world.put(hero.getId(), hero);

		// -- sanitize ------------------------------------------------------------
		final String cleaned = org.l2jmobius.gameserver.livingpop.LivingSpotlight.sanitize("  Go\u0000 see\u007F me fight!  ");
		check("control chars stripped, trimmed", "Go see me fight!".equals(cleaned), "got: '" + cleaned + "'");
		check("blank text is null", org.l2jmobius.gameserver.livingpop.LivingSpotlight.sanitize("   ") == null, "not null");
		final StringBuilder eighty = new StringBuilder();
		for (int i = 0; i < 80; i++)
		{
			eighty.append('x');
		}
		check("exactly 80 chars is fine", org.l2jmobius.gameserver.livingpop.LivingSpotlight.sanitize(eighty.toString()) != null, "80 rejected");
		check("longer than 80 is null", org.l2jmobius.gameserver.livingpop.LivingSpotlight.sanitize(eighty + "x") == null, "81 accepted");

		// -- offer: queue, rejections never silent --------------------------------
		spot.offer(java.util.List.of(shout(7L, "Hero", "Watch me take the tower!")), world, 1000L);
		check("valid shout queued", spot.pending() == 1, "pending=" + spot.pending());

		spot.offer(java.util.List.of(shout(7L, "Hero", "   ")), world, 1001L);
		check("empty text rejected", spot.pending() == 1, "pending=" + spot.pending());
		check("empty text acks on the bot", lastDecision(hero).startsWith("Spotlight rejected"), "ack: '" + lastDecision(hero) + "'");

		spot.offer(java.util.List.of(shout(999L, "Ghost", "hello")), world, 1002L);
		check("unknown bot skipped", spot.pending() == 1, "pending=" + spot.pending());

		spot.offer(java.util.List.of(shout(7L, "Impostor", "hello")), world, 1003L);
		check("name mismatch skipped", spot.pending() == 1, "pending=" + spot.pending());

		spot.offer(java.util.List.of(shout(7L, "Hero", "Watch me take the tower!")), world, 1004L);
		check("same shout twice is one queue entry", spot.pending() == 1, "pending=" + spot.pending());

		// -- drain: delivery, wait-then-expire ------------------------------------
		final StringBuilder said = new StringBuilder();
		final org.l2jmobius.gameserver.livingpop.LivingSpotlight.Say yes = (botId, botName, text) ->
		{
			said.append(text);
			return true;
		};
		final org.l2jmobius.gameserver.livingpop.ColdBot runner = bot(9, "Runner");
		world.put(runner.getId(), runner);
		spot.offer(java.util.List.of(shout(9L, "Runner", "Catch me if you can")), world, 1005L);
		check("two bots queued", spot.pending() == 2, "pending=" + spot.pending());

		final int[] done = spot.drain(world, yes, 2000L);
		check("both delivered in one pass", done[0] == 2, "delivered=" + done[0]);
		check("queue empty after delivery", spot.pending() == 0, "pending=" + spot.pending());
		check("hero ack says the shout", lastDecision(hero).equals("Spotlight delivered: Watch me take the tower!"), "ack: '" + lastDecision(hero) + "'");
		check("the world heard both lines", said.toString().equals("Watch me take the tower!Catch me if you can"), "heard: '" + said + "'");

		// wait semantics: a cold bot holds the shout for MAX_PASSES-1, then expires audibly
		final org.l2jmobius.gameserver.livingpop.ColdBot sleeper = bot(11, "Sleeper");
		world.put(sleeper.getId(), sleeper);
		spot.offer(java.util.List.of(shout(11L, "Sleeper", "Anyone home?")), world, 3000L);
		final org.l2jmobius.gameserver.livingpop.LivingSpotlight.Say no = (botId, botName, text) -> false;
		final int maxPasses = org.l2jmobius.gameserver.livingpop.LivingSpotlight.MAX_PASSES;
		for (int pass = 1; pass < maxPasses; pass++)
		{
			spot.drain(world, no, 3000L + pass);
		}
		check("shout waits while the bot is cold", spot.pending() == 1, "pending=" + spot.pending());
		spot.drain(world, no, 3000L + maxPasses + 1);
		check("expired after the last pass", spot.pending() == 0, "pending=" + spot.pending());
		check("expiry acks on the bot", lastDecision(sleeper).startsWith("Spotlight expired"), "ack: '" + lastDecision(sleeper) + "'");

		// a bot that leaves the world mid-wait: the shout is dropped, nothing throws
		final org.l2jmobius.gameserver.livingpop.ColdBot gone = bot(13, "Gone");
		world.put(gone.getId(), gone);
		spot.offer(java.util.List.of(shout(13L, "Gone", "wait for me")), world, 4000L);
		world.remove(gone.getId());
		final int[] dropped = spot.drain(world, yes, 4001L);
		check("a vanished bot drops the shout cleanly", spot.pending() == 0 && dropped[0] == 0, "pending=" + spot.pending() + " delivered=" + dropped[0]);

		if (_failures > 0)
		{
			System.out.println("LivingSpotlightTest: " + _failures + " failure(s)");
			System.exit(1);
		}
		System.out.println("LivingSpotlightTest: OK");
	}
}
