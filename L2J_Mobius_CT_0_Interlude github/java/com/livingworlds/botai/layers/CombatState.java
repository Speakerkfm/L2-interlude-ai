package com.livingworlds.botai.layers;

/**
 * L0 combat states of a hot bot (Wi 1.2, TDD §4.2). Fourteen states, one
 * owner: {@link L0CombatFsm}. Phase-1 scope: the FSM is the <i>PvP contour</i>
 * — PvE hunting stays with the build's own drivers (owner decision "flag
 * only, don't touch the phantom subsystems"), so IDLE/PATROL mean "no PvP
 * stimulus, the build's drivers own the bot".
 *
 * Phase-1 stubs (no entering rule yet, transitions still defined so nothing
 * throws): ASSIST and SUPPORT are wired in Wi 1.4/1.5 (assist protocol),
 * TOWN/SHOP town errands arrive with L2 economy (Phase 2).
 */
public enum CombatState
{
	IDLE,
	PATROL,
	ENGAGE,
	KITE,
	ASSIST,
	FOCUS_FIRE,
	HEAL_ALLY,
	SUPPORT,
	RETREAT,
	REGROUP,
	RESPAWN_RUN,
	TOWN,
	SHOP,
	DEAD
}
