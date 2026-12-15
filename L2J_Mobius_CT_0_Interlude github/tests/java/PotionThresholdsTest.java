/*
 * Wi [PHASE-1.2] potion-thresholds acceptance harness (spec AC3).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Matrix over states x boundary(+-1) for USE_HP_POTION / USE_MP_POTION:
 * potions fire at pct <= threshold, only in combat-facing states
 * (ENGAGE, KITE, FOCUS_FIRE, HEAL_ALLY, RETREAT, ASSIST); peace states
 * (PATROL, IDLE, REGROUP, TOWN, SHOP, RESPAWN_RUN, DEAD) defer to the
 * build's own PvE/consumable logic (map §0: don't fight the drivers).
 */
public class PotionThresholdsTest
{
	private static int _failures = 0;

	private static void check(String name, boolean ok, String detail)
	{
		if (!ok)
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	public static void main(String[] args)
	{
		final var C = com.livingworlds.botai.layers.CombatAction.USE_HP_POTION;
		final var M = com.livingworlds.botai.layers.CombatAction.USE_MP_POTION;
		final var fsm = com.livingworlds.botai.layers.L0CombatFsm.class;
		final int hp = com.livingworlds.botai.config.BotAiConfig.POTION_HP_PCT;
		final int mp = com.livingworlds.botai.config.BotAiConfig.POTION_MP_PCT;

		final var combat = new com.livingworlds.botai.layers.CombatState[]
		{
			com.livingworlds.botai.layers.CombatState.ENGAGE, com.livingworlds.botai.layers.CombatState.KITE, com.livingworlds.botai.layers.CombatState.FOCUS_FIRE, com.livingworlds.botai.layers.CombatState.HEAL_ALLY, com.livingworlds.botai.layers.CombatState.RETREAT, com.livingworlds.botai.layers.CombatState.ASSIST
		};
		final var peace = new com.livingworlds.botai.layers.CombatState[]
		{
			com.livingworlds.botai.layers.CombatState.PATROL, com.livingworlds.botai.layers.CombatState.IDLE, com.livingworlds.botai.layers.CombatState.REGROUP, com.livingworlds.botai.layers.CombatState.TOWN, com.livingworlds.botai.layers.CombatState.SHOP, com.livingworlds.botai.layers.CombatState.RESPAWN_RUN, com.livingworlds.botai.layers.CombatState.DEAD
		};

		for (var st : combat)
		{
			// A stimulus that keeps the bot in `st` (hostile near, mid range, healthy otherwise).
			var hold = com.livingworlds.botai.layers.CombatStimulus.builder().hostileNearby(true).hostileDistance(500).selfHpPct(100).selfMpPct(100).partyLowestHpPct(100).build();
			// A neutral hostile may legitimately re-route FOCUS_FIRE/HEAL_ALLY to ENGAGE; what must hold is combat-facing.
			var t0 = com.livingworlds.botai.layers.L0CombatFsm.next(st, hold);
			check("hold-" + st, java.util.List.of(combat).contains(t0.state()), "neutral hostile keeps " + st + " combat-facing, got " + t0.state());
			var at = com.livingworlds.botai.layers.CombatStimulus.builder().hostileNearby(true).hostileDistance(500).selfHpPct(hp).selfMpPct(mp).partyLowestHpPct(100).build();
			var t = com.livingworlds.botai.layers.L0CombatFsm.next(st, at);
			check("hp-at-" + st, t.actions().contains(C), st + " HP==threshold must drink: " + t.actions());
			check("mp-at-" + st, t.actions().contains(M), st + " MP==threshold must drink: " + t.actions());
			var below = com.livingworlds.botai.layers.CombatStimulus.builder().hostileNearby(true).hostileDistance(500).selfHpPct(hp - 1).selfMpPct(mp - 1).partyLowestHpPct(100).build();
			t = com.livingworlds.botai.layers.L0CombatFsm.next(st, below);
			check("hp-below-" + st, t.actions().contains(C), st + " HP<threshold must drink: " + t.actions());
			var above = com.livingworlds.botai.layers.CombatStimulus.builder().hostileNearby(true).hostileDistance(500).selfHpPct(hp + 1).selfMpPct(mp + 1).partyLowestHpPct(100).build();
			t = com.livingworlds.botai.layers.L0CombatFsm.next(st, above);
			check("hp-above-" + st, !t.actions().contains(C), st + " HP>threshold must not drink: " + t.actions());
			check("mp-above-" + st, !t.actions().contains(M), st + " MP>threshold must not drink: " + t.actions());
		}

		for (var st : peace)
		{
			var at = com.livingworlds.botai.layers.CombatStimulus.builder().hostileNearby(false).selfHpPct(1).selfMpPct(1).partyLowestHpPct(100).build();
			var t = com.livingworlds.botai.layers.L0CombatFsm.next(st, at);
			check("peace-none-" + st, !t.actions().contains(C) && !t.actions().contains(M), st + " peace must not drink: " + t.actions());
		}

		System.out.println(_failures == 0 ? "PotionThresholdsTest OK (0 failures)" : "PotionThresholdsTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
