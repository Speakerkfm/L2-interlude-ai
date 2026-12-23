package org.l2jmobius.gameserver.livingpop;

/**
 * BOT-2026-074: the dream a bot chases. A pure derivation of its lane (BOT-2026-072) and the
 * state it already carries: the tycoon names the next enchant step for its weapon, the duelist
 * the level of the rival just above it, the warlord its clan's next level (or a clan to join).
 * Nothing is stored: the dream is always the nearest achievable milestone on the bot's own
 * path, so it can never hang out of reach, and passing a milestone rolls the next dream at
 * once - the caller reads the change as the fulfillment.
 */
public final class StatusDream
{
	/** The dream: a named milestone on the bot's lane. */
	public record Dream(int kind, int target, String text)
	{
	}

	/** The tycoon's dream: its weapon's next enchant step. */
	public static final int KIND_WEAPON = 1;

	/** The duelist's dream: out-leveling the rival just above it. */
	public static final int KIND_OUTLEVEL = 2;

	/** The warlord's dream: its clan's next level, or a clan to join. */
	public static final int KIND_CLAN = 3;

	/** The weapon step a tycoon aims past the safe one (the gambler's own ladder, Enchanting.GAMBLE_TARGET's shape). */
	public static final int WEAPON_STEP = 1;

	private StatusDream()
	{
	}

	/**
	 * The bot's dream.
	 * @param kind its lane, never null
	 * @param weaponEnchant its weapon's enchant level now
	 * @param rivalLevel the level of the rival just above it (its own when none runs above)
	 * @param clanLevel its clan's level, 0 for none
	 * @return the nearest milestone on its lane, never null
	 */
	public static Dream of(StatusArchetype kind, int weaponEnchant, int rivalLevel, int clanLevel)
	{
		switch (kind)
		{
			case TYCOON:
			{
				final int step = Math.max(1, weaponEnchant + WEAPON_STEP);
				return new Dream(KIND_WEAPON, step, "Take its weapon to +" + step);
			}
			case DUELIST:
			{
				final int level = Math.max(1, rivalLevel);
				return new Dream(KIND_OUTLEVEL, level, "Out-level the rival at " + level);
			}
			default:
			{
				return (clanLevel < 1) ? new Dream(KIND_CLAN, 1, "Join a clan") : new Dream(KIND_CLAN, clanLevel + 1, "Raise its clan to level " + (clanLevel + 1));
			}
		}
	}

	/**
	 * Whether one dream is the next step past another on the same lane: the caller reads this
	 * as the earlier dream having been fulfilled (the weapon step rose, the rival to out-level
	 * got higher, the clan level climbed). A lane change is not a fulfillment - it is a reroll.
	 * @param before the dream the last pass saw
	 * @param now the dream this pass gives
	 * @return true when the same lane's milestone moved up
	 */
	public static boolean fulfilled(Dream before, Dream now)
	{
		return (before != null) && (now != null) && (before.kind() == now.kind()) && (now.target() > before.target());
	}
}
