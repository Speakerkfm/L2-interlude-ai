package com.livingworlds.botai.layers;

/**
 * Actions the L0 FSM asks the game side to perform (Wi 1.2). The FSM only
 * decides; execution belongs to the stand adapter (kernel/LivingBotAdapter in
 * BotAiBootstrap), which maps actions onto existing engine paths: moves via
 * GeoEngine + setIntention(MOVE_TO), potions via ItemHandler, casts via the
 * phantom combat engine (wired in Wi 1.4 when L1 provides legal targets).
 */
public enum CombatAction
{
	NONE,
	MOVE_AWAY,
	MOVE_TO_SAFE,
	ATTACK_TARGET,
	ASSIST_FOCUS,
	HEAL_LOWEST,
	USE_HP_POTION,
	USE_MP_POTION,
	RESPAWN_RUN
}
