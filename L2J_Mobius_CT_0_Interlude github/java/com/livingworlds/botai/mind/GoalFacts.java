package com.livingworlds.botai.mind;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * Everything the §4.4 utility comparison is allowed to see (Wi 2.6).
 */
public record GoalFacts(
	double gearScore,        // 1.0 = geared to level norm
	int adenaDeficitPct,     // % below the level's adena norm
	int inventoryPct,        // 0..100 full
	int grudgeSeverity,      // open grudge sum
	int hpPct,               // 0..100
	int revengeDeclared,     // 1 = clan revenge is on
	double partyAggression,  // mean trait
	double legalTargetNear,  // 1.0 = a legal §4.3 target is in range
	int distanceToSpot)      // to the candidate farm anchor
{
}
