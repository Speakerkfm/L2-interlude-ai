package com.livingworlds.botai.layers;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * M49 (BOT-2026-056, 2026-12-23): hp-aware fight fatigue.
 *
 * The Wi 2.9c watchdog ended every unresolved fight at FIGHT_MAX_MS (45s).
 * Live proof it over-fires: a warless day produced 2006 stalemate disengages
 * and zero PvP kills in 6h while SUM(characters.pvpkills) stayed frozen —
 * potion-stocked same-level targets do not die inside 45s, so the cap cut
 * every fight exactly before the lethal window. A wounded target with a
 * healthy aggressor now gets pressed: the fight runs on to
 * FIGHT_PRESS_MAX_MS while target hp < PRESS_TARGET_HP and own hp >
 * PRESS_SELF_HP. Healthy targets, healed targets and wounded selves still
 * fatigue at the original cap — no suicide pressing, no infinite grind.
 *
 * Game-free decision core: engine facts come in as parameters, no LOGGER
 * (the adapter logs the one press episode per fight).
 */
public final class FightFatigue
{
	private FightFatigue()
	{
	}

	/** True when the fight must end now (fatigue or press window spent). */
	public static boolean shouldDisengage(long fightMs, double targetHpFrac, double selfHpFrac)
	{
		if (fightMs <= BotAiConfig.FIGHT_MAX_MS)
		{
			return false;
		}
		final boolean press = (targetHpFrac < BotAiConfig.PRESS_TARGET_HP) && (selfHpFrac > BotAiConfig.PRESS_SELF_HP);
		return !press || (fightMs > BotAiConfig.FIGHT_PRESS_MAX_MS);
	}

	/** True while inside the extended window — the adapter logs this once per fight. */
	public static boolean pressing(long fightMs, double targetHpFrac, double selfHpFrac)
	{
		return (fightMs > BotAiConfig.FIGHT_MAX_MS) && !shouldDisengage(fightMs, targetHpFrac, selfHpFrac);
	}
}
