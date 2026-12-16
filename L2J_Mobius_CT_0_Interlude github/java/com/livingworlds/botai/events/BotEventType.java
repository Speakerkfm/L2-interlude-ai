package com.livingworlds.botai.events;

/**
 * The kinds of things the botai layers report about themselves (Wi 1.7).
 * Flat and closed: new kinds are a code change, on purpose.
 */
public enum BotEventType
{
	KILL,
	DEATH,
	FOCUS_CHANGE,
	TARGET_SWITCH,
	RETREAT,
	REGROUP,
	PURSUE_START,
	PURSUE_BREAK,
	POTION,
	/** §9.7 spontaneous skirmish trigger (Wi 2.5); targetId = defending leader. */
	AMBUSH_STARTED,
	/** §4.4 goal switch (Wi 2.6); meta = Goal.ordinal(). */
	GOAL_CHANGE,
	/** §9.8 zone-anchor transition (Wi 2.7). */
	ZONE_ENTER,
	ZONE_LEAVE,
	/** §8.3 council-executed war transition (Wi 3.4). */
	CLAN_WAR_STARTED,
	CLAN_WAR_ENDED
}
