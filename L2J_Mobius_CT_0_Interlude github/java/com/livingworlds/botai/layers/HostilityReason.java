package com.livingworlds.botai.layers;

/**
 * Why a candidate counts as hostile (TDD §4.3 legality table). Legality works
 * without a formal clan war: any single source makes the target scoreable.
 * AMBUSH (aggression-trait ambushes, §9.7) arrives with personality traits in
 * Phase 2 — the reason exists so the scoring layer needs no later change.
 */
public enum HostilityReason
{
	NONE,
	CLAN_WAR,
	SPOT_CONTEST,
	PK_HUNT,
	FACTION_ENEMY,
	GRUDGE,
	FLAGGED_PK,
	AMBUSH,
	/** M35 (owner request): the murderer rampage — a karma-stained bot whose
	 * only goal is clearing the location of foreign players until death. */
	MURDER
}
