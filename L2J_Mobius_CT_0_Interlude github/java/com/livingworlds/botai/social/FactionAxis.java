package com.livingworlds.botai.social;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Wi 4.6 (§9.4): the Ketra/Varka faction axis. Clans split deterministically;
 * only the faction anchors (Goddard) arm the hostility; faction kills carry a
 * vendetta grudge boost. Deterministic, no LLM (§7.6).
 */
public final class FactionAxis
{
	public enum Faction
	{
		NONE,
		KETRA,
		VARKA
	}

	private FactionAxis()
	{
	}

	/** Stable clan → faction split (no clan data needed: hash of the id). */
	public static Faction of(int clanId)
	{
		if (clanId <= 0)
		{
			return Faction.NONE;
		}
		return splitmix(clanId * 0x465A4B49L) % 2 == 0 ? Faction.KETRA : Faction.VARKA;
	}

	/** Opposing factions are hostile; same faction and neutrals are not. */
	public static boolean hostile(Faction a, Faction b)
	{
		return (a != Faction.NONE) && (b != Faction.NONE) && (a != b);
	}

	/** §9.4: only the Goddard outposts arm the axis. */
	public static boolean inFactionZone(String anchorKey)
	{
		if (anchorKey == null)
		{
			return false;
		}
		final String k = anchorKey.toLowerCase();
		return k.startsWith("ketra") || k.startsWith("varka");
	}

	public static int grudgeBoost()
	{
		return BotAiConfig.FACTION_GRUDGE_BOOST;
	}

	/** Grudge severity weight for a kill: vendetta inside, normal outside. */
	public static int grudgeForKill(boolean inFactionZone)
	{
		return inFactionZone ? BotAiConfig.FACTION_GRUDGE_BOOST : 1;
	}

	private static long splitmix(long seed)
	{
		seed += 0x9E3779B97F4A7C15L;
		seed = (seed ^ (seed >>> 30)) * 0xBF58476D1CE4E5B9L;
		seed = (seed ^ (seed >>> 27)) * 0x94D049BB133111EBL;
		return seed >>> 1;
	}
}
