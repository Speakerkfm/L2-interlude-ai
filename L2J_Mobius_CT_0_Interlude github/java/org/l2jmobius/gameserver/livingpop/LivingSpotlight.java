/*
 * Copyright (c) 2013 L2jMobius
 *
 * This program is free software; you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation; either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program; if not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The spectator Spotlight channel (SP-4/T-35): the Arena monitor adds a {@code "shout"} list to
 * {@code LivingPopulation-requests.json}, a viewer's line for a named bot. The line must reach the
 * bot's mouth while it is hot, or expire audibly — never vanish silently. A cold bot holds its
 * line for {@link #MAX_PASSES} resolver passes, then the line is dropped with a decisions ack the
 * monitor can see; an unknown bot or a name that does not match is refused up front.
 *
 * <p>Thread-safe: {@link #offer} runs where the request file is read, {@link #drain} on the same
 * pass thread, so one lock covers both.
 */
public final class LivingSpotlight
{
	/** The longest line a viewer may put in a bot's mouth. */
	public static final int MAX_TEXT = 80;

	/** How many resolver passes a line waits for a cold bot before it expires. */
	public static final int MAX_PASSES = 12;

	private static final int LAST_PASS = 1;

	private static final Logger LOGGER = Logger.getLogger(LivingSpotlight.class.getName());

	/** Says the line in the world. {@code false}: the bot is not live right now, or the public chat budget is full. */
	@FunctionalInterface
	public interface Say
	{
		boolean say(long botId, String botName, String text);
	}

	private record Line(long botId, String botName, String text, int passesLeft)
	{
	}

	private final List<Line> _pending = new ArrayList<>();
	private final Set<Long> _known = new HashSet<>();

	public LivingSpotlight()
	{
	}

	/**
	 * Takes the request file's {@code shout} list. Every entry names a bot ({@code id} and {@code name}) and a
	 * {@code text}; a bot that is not in the world, or a name that does not match, is refused loudly, a known bot's
	 * refusal is acked in its decisions so the monitor can see it.
	 * @param entries the raw JSON list
	 * @param byId the world's bots by id
	 * @param now the sim time, for the acks
	 */
	public synchronized void offer(List<?> entries, Map<Long, ColdBot> byId, long now)
	{
		if (entries == null)
		{
			return;
		}
		for (Object entry : entries)
		{
			takeOne(entry, byId, now);
		}
	}

	/**
	 * One resolver pass over the queue: every line whose bot is live now is said; a line whose bot stays cold loses a
	 * pass, and a line out of passes is dropped with a decisions ack.
	 * @param byId the world's bots by id
	 * @param say how a line is said in the world
	 * @param now the sim time, for the acks
	 * @return {lines said, lines expired}
	 */
	public synchronized int[] drain(Map<Long, ColdBot> byId, Say say, long now)
	{
		int saidCount = 0;
		int expired = 0;
		final List<Line> keep = new ArrayList<>(_pending.size());
		final Set<Long> stillQueued = new HashSet<>();
		for (Line line : _pending)
		{
			final ColdBot bot = byId.get(line.botId());
			if (bot == null)
			{
				refused("the spotlight line for " + line.botName() + " is dropped: the bot left the world.");
				continue;
			}
			if (say.say(line.botId(), line.botName(), line.text()))
			{
				bot.getDecisions().add(now, null, "Spotlight delivered: " + line.text());
				saidCount++;
			}
			else if (line.passesLeft() > LAST_PASS)
			{
				keep.add(new Line(line.botId(), line.botName(), line.text(), line.passesLeft() - 1));
				stillQueued.add(line.botId());
			}
			else
			{
				bot.getDecisions().add(now, null, "Spotlight expired: the bot stayed out of the world for " + MAX_PASSES + " passes");
				expired++;
			}
		}
		_pending.clear();
		_pending.addAll(keep);
		_known.clear();
		_known.addAll(stillQueued);
		return new int[]
		{
			saidCount,
			expired
		};
	}

	/** @return how many lines wait for their bot. */
	public synchronized int pending()
	{
		return _pending.size();
	}

	/**
	 * A viewer line as a bot may say it: control characters out, ends trimmed. {@code null} for a line that is empty
	 * or longer than {@link #MAX_TEXT} — those are refused, not cut (the viewer sees the limit in the shop).
	 * @param text the raw viewer text
	 * @return the sayable line, or null
	 */
	public static String sanitize(String text)
	{
		if (text == null)
		{
			return null;
		}
		final String cleaned = text.replaceAll("\\p{Cc}", "").trim();
		if (cleaned.isEmpty() || (cleaned.length() > MAX_TEXT))
		{
			return null;
		}
		return cleaned;
	}

	private void takeOne(Object entry, Map<Long, ColdBot> byId, long now)
	{
		if (!(entry instanceof Map<?, ?> request) || !(request.get("id") instanceof Number id))
		{
			refused("a spotlight request without a bot id is ignored.");
			return;
		}
		final ColdBot bot = byId.get(id.longValue());
		final Object name = request.get("name");
		if ((bot == null) || !(name instanceof String botName) || !botName.equals(bot.getName()))
		{
			refused("spotlight for " + name + " (" + id + ") refused: no such bot in the world.");
			return;
		}
		queue(bot, botName, request.get("text"), now);
	}

	private void queue(ColdBot bot, String botName, Object raw, long now)
	{
		final String text = sanitize(raw instanceof String line ? line : "");
		if (text == null)
		{
			final boolean blank = !(raw instanceof String line) || line.isBlank();
			bot.getDecisions().add(now, null, blank ? "Spotlight rejected: empty text" : "Spotlight rejected: text longer than " + MAX_TEXT);
			return;
		}
		if (_known.add(bot.getId()))
		{
			_pending.add(new Line(bot.getId(), botName, text, MAX_PASSES));
		}
	}

	private void refused(String message)
	{
		if (LOGGER.isLoggable(Level.INFO))
		{
			LOGGER.info("LivingPopulation: " + message);
		}
	}
}
