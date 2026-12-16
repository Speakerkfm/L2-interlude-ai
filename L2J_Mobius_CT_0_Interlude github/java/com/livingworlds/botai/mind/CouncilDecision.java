package com.livingworlds.botai.mind;

/**
 * Wi 3.3: one parsed council reply (§7.3). target() is the name from params
 * (war/revenge/peace targets); null when the action has none.
 */
public record CouncilDecision(String action, String target, double confidence, String rationale)
{
	private static final java.util.Set<String> MENU = java.util.Set.of("war_declare", "peace_offer", "alliance_offer", "alliance_break", "revenge_focus", "spot_claim", "budget_alloc", "recruit_accept", "hold");

	public boolean onMenu()
	{
		return MENU.contains(action);
	}

	/** Extracts the first JSON object; survives markdown fences and prose. */
	public static CouncilDecision parse(String raw)
	{
		if (raw == null)
		{
			return null;
		}
		String s = raw.replace("```json", "").replace("```", "");
		final int open = s.indexOf('{');
		final int close = s.lastIndexOf('}');
		if ((open < 0) || (close <= open))
		{
			return null;
		}
		s = s.substring(open, close + 1);
		final String action = jsonValue(s, "action");
		if (action == null)
		{
			return null;
		}
		final String target = jsonValue(s, "target");
		double conf = 0;
		final String c = jsonValue(s, "confidence");
		if (c != null)
		{
			try
			{
				conf = Double.parseDouble(c);
			}
			catch (NumberFormatException ignored)
			{
			}
		}
		return new CouncilDecision(action, target, conf, jsonValue(s, "rationale"));
	}

	private static String jsonValue(String json, String field)
	{
		final int i = json.indexOf("\"" + field + "\"");
		if (i < 0)
		{
			return null;
		}
		final int colon = json.indexOf(':', i + field.length() + 2);
		if (colon < 0)
		{
			return null;
		}
		int j = colon + 1;
		while ((j < json.length()) && Character.isWhitespace(json.charAt(j)))
		{
			j++;
		}
		if (j >= json.length())
		{
			return null;
		}
		if (json.charAt(j) == '"')
		{
			final int e = json.indexOf('"', j + 1);
			return e > j ? json.substring(j + 1, e) : null;
		}
		int e = j;
		while ((e < json.length()) && ",}".indexOf(json.charAt(e)) < 0)
		{
			e++;
		}
		return json.substring(j, e).trim();
	}
}
