package com.livingworlds.botai.layers;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.livingworlds.botai.config.BotAiConfig;

/**
 * L0 combat finite-state machine (Wi 1.2, TDD §4.2): a pure function
 * {@link #next(CombatState, CombatStimulus)} plus a per-bot state map. All
 * thresholds come from {@link BotAiConfig} so tuning is a config change.
 *
 * Decision order (first match wins; the harness pins every rule):
 * <ol>
 * <li>dead stimulus absorbs everything → DEAD
 * <li>DEAD + alive → RESPAWN_RUN; arrival → PATROL; ambush → ENGAGE
 * <li>retreatSignal or selfHp ≤ RETREAT_HP_PCT outranks any engagement → RETREAT;
 *     at safe point → REGROUP; regroup holds until partyAlive ≥ REGROUP_MIN_ALIVE
 * <li>kite hysteresis (archers): enter under KITE_MIN_RANGE, leave at KITE_SAFE_RANGE
 * <li>healer: ally at/below HEAL_START_PCT → HEAL_ALLY until HEAL_STOP_PCT
 * <li>hostile: archer too close → KITE; focus target → FOCUS_FIRE; else ENGAGE
 * <li>combat state without hostile → PATROL (PvE defer)
 * <li>peace in town → TOWN → SHOP cycle (Phase-2 stubs)
 * <li>IDLE → PATROL; stubs ASSIST/SUPPORT behave like ENGAGE (hostile holds,
 *     peace parks) until Wi 1.4/1.5 wire them
 * </ol>
 * Potions append in combat-facing states (see {@link #potions}).
 */
public final class L0CombatFsm
{
	/** Resulting state plus the actions the adapter should execute. */
	public record Transition(CombatState state, List<CombatAction> actions)
	{
	}

	/** States where the FSM may drink combat potions. */
	private static final CombatState[] COMBAT_STATES =
	{
		CombatState.ENGAGE, CombatState.KITE, CombatState.FOCUS_FIRE, CombatState.HEAL_ALLY, CombatState.RETREAT, CombatState.ASSIST
	};

	private final Map<Long, CombatState> _states = new ConcurrentHashMap<>();

	public L0CombatFsm()
	{
	}

	/** One step for a bot tracked by this FSM instance; updates its state. */
	public Transition step(long botId, CombatStimulus stimulus)
	{
		final CombatState current = _states.getOrDefault(botId, CombatState.IDLE);
		final Transition t = next(current, stimulus);
		_states.put(botId, t.state());
		return t;
	}

	/** Current state of a bot (IDLE for unknown/forgotten bots). */
	public CombatState stateOf(long botId)
	{
		return _states.getOrDefault(botId, CombatState.IDLE);
	}

	/** Drops a bot (adapter detach) so a later re-attach starts clean. */
	public void forget(long botId)
	{
		_states.remove(botId);
	}

	/** Pure transition function; never throws, null-safe. */
	public static Transition next(CombatState current, CombatStimulus s)
	{
		if (current == null)
		{
			current = CombatState.IDLE;
		}
		if (s == null)
		{
			s = CombatStimulus.builder().build();
		}

		// 1. death absorbs everything
		if (s.dead())
		{
			return new Transition(CombatState.DEAD, List.of(CombatAction.NONE));
		}
		if (current == CombatState.DEAD)
		{
			return new Transition(CombatState.RESPAWN_RUN, List.of(CombatAction.RESPAWN_RUN));
		}
		if (current == CombatState.RESPAWN_RUN)
		{
			if (s.hostileNearby())
			{
				return withPotions(CombatState.ENGAGE, base(CombatAction.ATTACK_TARGET), s);
			}
			if (s.atSafePoint())
			{
				return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
			}
			return new Transition(CombatState.RESPAWN_RUN, List.of(CombatAction.RESPAWN_RUN));
		}

		// 2. retreat outranks engagement (signal or own HP while a fight is on —
		// at peace the build's own rest cycle owns recovery, map §7); once started
		// it is sticky until the safe point: a mid-run flip back would be the
		// zergy oscillation §9 wants avoided, not a recovery. REGROUP holds the
		// ground it reached: a fresh retreat from there is the loss-based call
		// of the decision layer (Wi 1.6), not the same signal replayed.
		// Wi 2.2: per-bot threshold (aggression) when the adapter provides one
		final int retreatBelow = s.retreatHpPct() > 0 ? s.retreatHpPct() : BotAiConfig.RETREAT_HP_PCT;
		if ((current != CombatState.REGROUP) && (s.retreatSignal() || (current == CombatState.RETREAT) || (s.hostileNearby() && (s.selfHpPct() <= retreatBelow))))
		{
			if (s.atSafePoint())
			{
				return new Transition(CombatState.REGROUP, List.of(CombatAction.NONE));
			}
			return withPotions(CombatState.RETREAT, base(CombatAction.MOVE_TO_SAFE), s);
		}
		if (current == CombatState.REGROUP)
		{
			if (s.partyAliveCount() >= BotAiConfig.REGROUP_MIN_ALIVE)
			{
				return hostileOrPatrol(s);
			}
			return new Transition(CombatState.REGROUP, List.of(CombatAction.NONE));
		}

		// 3. kite hysteresis (checked before generic combat so the exit edge is exact)
		if (current == CombatState.KITE)
		{
			if (!s.hostileNearby())
			{
				return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
			}
			if (s.hostileDistance() >= BotAiConfig.KITE_SAFE_RANGE)
			{
				return withPotions(CombatState.ENGAGE, base(CombatAction.ATTACK_TARGET), s);
			}
			return withPotions(CombatState.KITE, base(CombatAction.MOVE_AWAY), s);
		}

		// 4. healer: the wounded ally outranks the enemy
		if (s.isHealer() && (s.partyLowestHpPct() <= BotAiConfig.HEAL_START_PCT))
		{
			return withPotions(CombatState.HEAL_ALLY, base(CombatAction.HEAL_LOWEST), s);
		}
		if ((current == CombatState.HEAL_ALLY) && (s.partyLowestHpPct() < BotAiConfig.HEAL_STOP_PCT))
		{
			return withPotions(CombatState.HEAL_ALLY, base(CombatAction.HEAL_LOWEST), s);
		}

		// 5. combat entry / hold
		if (s.hostileNearby())
		{
			if (s.isArcher() && (s.hostileDistance() < BotAiConfig.KITE_MIN_RANGE))
			{
				return withPotions(CombatState.KITE, base(CombatAction.MOVE_AWAY), s);
			}
			if (s.focusTargetPresent())
			{
				return withPotions(CombatState.FOCUS_FIRE, base(CombatAction.ATTACK_TARGET), s);
			}
			return withPotions(CombatState.ENGAGE, base(CombatAction.ATTACK_TARGET), s);
		}

		// 6. combat states without a hostile park; town errands (Phase-2 stubs)
		switch (current)
		{
			case ENGAGE:
			case FOCUS_FIRE:
			case HEAL_ALLY:
			case ASSIST:
			case SUPPORT:
				return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
			default:
				break;
		}
		// Town errands (Phase-2 stubs): enter TOWN, SHOP while due, back to
		// TOWN when done, PATROL once out of town.
		if (s.inTown())
		{
			if (s.shopDue())
			{
				return new Transition(CombatState.SHOP, List.of(CombatAction.NONE));
			}
			if (current == CombatState.SHOP)
			{
				return new Transition(CombatState.TOWN, List.of(CombatAction.NONE));
			}
			if (current == CombatState.TOWN)
			{
				return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
			}
			return new Transition(CombatState.TOWN, List.of(CombatAction.NONE));
		}
		if ((current == CombatState.TOWN) || (current == CombatState.SHOP))
		{
			return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
		}
		if (current == CombatState.IDLE)
		{
			return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
		}
		return new Transition(current, List.of(CombatAction.NONE)); // PATROL/TOWN hold
	}

	private static List<CombatAction> base(CombatAction primary)
	{
		return new ArrayList<>(List.of(primary));
	}

	private static Transition withPotions(CombatState state, List<CombatAction> actions, CombatStimulus s)
	{
		for (CombatState cs : COMBAT_STATES)
		{
			if (cs == state)
			{
				if (s.selfHpPct() <= BotAiConfig.POTION_HP_PCT)
				{
					actions.add(CombatAction.USE_HP_POTION);
				}
				if (s.selfMpPct() <= BotAiConfig.POTION_MP_PCT)
				{
					actions.add(CombatAction.USE_MP_POTION);
				}
				break;
			}
		}
		return new Transition(state, actions);
	}

	private static Transition hostileOrPatrol(CombatStimulus s)
	{
		if (s.hostileNearby())
		{
			if (s.focusTargetPresent())
			{
				return withPotions(CombatState.FOCUS_FIRE, base(CombatAction.ATTACK_TARGET), s);
			}
			return withPotions(CombatState.ENGAGE, base(CombatAction.ATTACK_TARGET), s);
		}
		return new Transition(CombatState.PATROL, List.of(CombatAction.NONE));
	}
}
