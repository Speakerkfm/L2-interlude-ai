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
	POTION
}
