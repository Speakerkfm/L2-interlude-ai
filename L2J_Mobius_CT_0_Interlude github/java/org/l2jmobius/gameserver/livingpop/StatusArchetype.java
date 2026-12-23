package org.l2jmobius.gameserver.livingpop;

/**
 * BOT-2026-072: the personal path to status. A bot's kind is a pure derivation from its stable
 * id and its five traits (sociability, ambition, loyalty, aggression, greed - all 0 to 100,
 * rolled once and saved in stats_json): the duelist follows its aggression, the tycoon its greed,
 * the warlord its sociability, and the stable splitmix roll of the id picks the lane inside those
 * weights. Nothing is stored: the same bot is the same kind forever, so every later consumer
 * (rivalries, dreams, defense) reads one consistent identity.
 */
public enum StatusArchetype
{
	/** Fights its way up: PvP, PK, holding the best hunting ground. */
	DUELIST,

	/** Buys its way up: the market, enchanting, everything money can reach. */
	TYCOON,

	/** Organizes its way up: the clan's level, wars, halls. */
	WARLORD;

	/**
	 * The kind a bot is, from its id and traits. Weights are the traits themselves, floored so
	 * even a flat personality splits into three even lanes.
	 * @param botId the bot's stable row id (the roll inside the weights)
	 * @param traits its personality, never null
	 * @return the kind, never null
	 */
	public static StatusArchetype of(long botId, BotTraits traits)
	{
		final double duelist = Math.max(1.0, traits.aggression());
		final double tycoon = Math.max(1.0, traits.greed());
		final double warlord = Math.max(1.0, traits.sociability());
		long h = (botId ^ 0x27D4EB2F165667C5L) * 0x9E3779B97F4A7C15L;
		h ^= (h >>> 29);
		final double pick = ((h >>> 11) / (double) (1L << 53)) * (duelist + tycoon + warlord);
		if (pick < duelist)
		{
			return DUELIST;
		}
		return (pick < (duelist + tycoon)) ? TYCOON : WARLORD;
	}
}
