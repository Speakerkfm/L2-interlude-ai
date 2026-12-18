package com.livingworlds.botai.social;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 3.2: pure builder of the §7.3 world_brief and persona blocks. All data
 * arrives as primitives — the engine-side collector (ClanSensor wiring) stays
 * thin and stand-covered. Budgets §7.6: brief ≤ 700 tokens, persona ≤ 120.
 */
public final class ClanBrief
{
	/** Immutable facts about one clan, as collected by the sensor. */
	public record ClanFacts(int clanId, String name, int power, long treasury, Set<Integer> warWith, Map<Integer, Integer> grudges, List<String> hotSpots)
	{
	}

	private ClanBrief()
	{
	}

	/** persona ≤ 120 tokens (§7.3): name, class, level, three traits. */
	public static String persona(String name, String clazz, int level, double aggression, double discipline, double ambition)
	{
		final String raw = "{имя: " + name + ", класс: " + clazz + ", уровень: " + level + "; черты: агрессия " + trim(aggression) + ", дисциплина " + trim(discipline) + ", амбиция " + trim(ambition) + "}";
		return clip(raw, BotAiConfig.LLM_PERSONA_MAX_TOKENS);
	}

	/** world_brief ≤ 700 tokens (§7.3): aggregates, never logs. */
	public static String worldBrief(int subjectClanId, List<ClanFacts> clans, List<String> legalActions)
	{
		ClanFacts self = null;
		final List<ClanFacts> others = new ArrayList<>();
		for (ClanFacts c : clans)
		{
			if (c.clanId() == subjectClanId)
			{
				self = c;
			}
			else
			{
				others.add(c);
			}
		}
		final StringBuilder sb = new StringBuilder(480);
		sb.append("{");
		if (self != null)
		{
			sb.append("\"power_self\":").append(self.power()).append(",\"treasury\":").append(self.treasury());
			final List<Integer> wars = new ArrayList<>(self.warWith());
			wars.sort(null);
			sb.append(",\"active_wars\":").append(wars);
			// grudges of the subject toward enemies, top-3 by severity
			self.grudges().entrySet().stream()
				.sorted(Map.Entry.<Integer, Integer>comparingByValue(Comparator.reverseOrder()))
				.limit(3)
				.forEach(e -> sb.append(",\"grudge_").append(nameOf(clans, e.getKey())).append("\":").append(e.getValue()));
			if (!self.hotSpots().isEmpty())
			{
				sb.append(",\"hot_spots\":").append(self.hotSpots());
			}
		}
		// neighbors: strongest first, capped to fit the budget
		others.sort(Comparator.comparingInt(ClanFacts::power).reversed());
		int budgetLeft = BotAiConfig.LLM_BRIEF_MAX_TOKENS - (sb.length() / 4) - 24;
		sb.append(",\"power_neighbors\":{");
		int written = 0;
		for (ClanFacts o : others)
		{
			final int cost = (o.name().length() + 8) / 4;
			if ((written >= 12) || (budgetLeft - cost < 8))
			{
				break;
			}
			if (written > 0)
			{
				sb.append(',');
			}
			sb.append('"').append(o.name()).append("\":").append(o.power());
			budgetLeft -= cost;
			written++;
		}
		sb.append("},\"LEGAL_ACTIONS\":").append(legalActions).append('}');
		return clip(sb.toString(), BotAiConfig.LLM_BRIEF_MAX_TOKENS);
	}

	private static String nameOf(List<ClanFacts> clans, int clanId)
	{
		for (ClanFacts c : clans)
		{
			if (c.clanId() == clanId)
			{
				return c.name();
			}
		}
		return String.valueOf(clanId);
	}

	private static String trim(double v)
	{
		return String.format(java.util.Locale.ROOT, "%.1f", v);
	}

	private static String clip(String s, int maxTokens)
	{
		final int maxChars = maxTokens * 4;
		return s.length() <= maxChars ? s : s.substring(0, maxChars - 1) + "…";
	}
}
