package com.livingworlds.botai.layers;

import java.util.List;

/**
 * Scripted CombatStimulus sequences for the dev-stand selftest injector
 * (botAiSelfTest, Wi 1.2 AC4): each materialized bot walks one script,
 * advancing one stimulus per injector tick, so the FSM's §4.2 edges become
 * observable in the server log without PvP sources. Game-free by design.
 *
 * The scripts together cover: engage/kite/exit, heal hysteresis, retreat
 * stickiness + regroup gate, death/respawn/ambush, town/shop stubs, focus
 * fire and potion thresholds.
 */
public final class SelfTestScripts
{
	private SelfTestScripts()
	{
	}

	public static final List<List<CombatStimulus>> SCRIPTS = List.of(
		// 1. archer: engage, kite in/out, exit
		List.of(CombatStimulus.builder().isArcher(true).build(),
			CombatStimulus.builder().isArcher(true).hostileNearby(true).hostileDistance(400).build(),
			CombatStimulus.builder().isArcher(true).hostileNearby(true).hostileDistance(200).build(),
			CombatStimulus.builder().isArcher(true).hostileNearby(true).hostileDistance(700).build(),
			CombatStimulus.builder().isArcher(true).build()),
		// 2. healer: heal enter/hold/exit under fire
		List.of(CombatStimulus.builder().isHealer(true).build(),
			CombatStimulus.builder().isHealer(true).hostileNearby(true).hostileDistance(300).partyLowestHpPct(25).build(),
			CombatStimulus.builder().isHealer(true).hostileNearby(true).hostileDistance(300).partyLowestHpPct(65).build(),
			CombatStimulus.builder().isHealer(true).hostileNearby(true).hostileDistance(300).partyLowestHpPct(90).build(),
			CombatStimulus.builder().isHealer(true).build()),
		// 3. retreat: pressure, low HP, arrival, regroup gate, re-engage
		List.of(CombatStimulus.builder().hostileNearby(true).hostileDistance(250).build(),
			CombatStimulus.builder().hostileNearby(true).hostileDistance(250).selfHpPct(30).build(),
			CombatStimulus.builder().atSafePoint(true).build(),
			CombatStimulus.builder().partyAliveCount(2).build(),
			CombatStimulus.builder().hostileNearby(true).hostileDistance(400).partyAliveCount(9).build(),
			CombatStimulus.builder().build()),
		// 4. death: die, revive, run back, ambushed
		List.of(CombatStimulus.builder().hostileNearby(true).hostileDistance(300).build(),
			CombatStimulus.builder().isDead(true).build(),
			CombatStimulus.builder().build(),
			CombatStimulus.builder().atSafePoint(true).build(),
			CombatStimulus.builder().hostileNearby(true).hostileDistance(300).build()),
		// 5. town errands (stubs)
		List.of(CombatStimulus.builder().inTown(true).build(),
			CombatStimulus.builder().inTown(true).shopDue(true).build(),
			CombatStimulus.builder().inTown(true).build(),
			CombatStimulus.builder().build()),
		// 6. focus fire + potion pressure
		List.of(CombatStimulus.builder().build(),
			CombatStimulus.builder().hostileNearby(true).hostileDistance(500).focusTargetPresent(true).build(),
			CombatStimulus.builder().hostileNearby(true).hostileDistance(200).focusTargetPresent(true).selfHpPct(35).selfMpPct(20).build(),
			CombatStimulus.builder().hostileNearby(true).hostileDistance(500).focusTargetPresent(true).build(),
			CombatStimulus.builder().build()));

	/** Script index for a bot: stable per bot, spread across scripts. */
	public static int scriptFor(long botId)
	{
		return (int) Math.floorMod(botId, SCRIPTS.size());
	}
}
