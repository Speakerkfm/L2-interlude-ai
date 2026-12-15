/*
 * Wi [PHASE-1.2] l0-fsm acceptance harness (ATDD, §0.2 / Прил. G.2).
 * Convention: standalone main() test, exit 0 = pass (tests/run_all.sh).
 *
 * Game-free: the FSM is a pure function (state, stimulus) -> (state, actions);
 * the Player-backed stimulus builder/executor is stand-only (Wi 1.3+ wiring).
 *
 * Checks (spec docs/specs/phase-1/l0-fsm.md AC2): the full §4.2 transition
 * table, one test per rule, incl. priorities and hystereses:
 *  - dead absorbs everything; DEAD -> RESPAWN_RUN on revive;
 *  - retreat (signal or selfHpPct <= RETREAT_HP_PCT) outranks engagement;
 *  - kite hysteresis: enter below KITE_MIN_RANGE, leave at KITE_SAFE_RANGE;
 *  - heal hysteresis: enter at HEAL_START_PCT, leave at HEAL_STOP_PCT;
 *  - regroup gate: leave at partyAliveCount >= REGROUP_MIN_ALIVE;
 *  - combat exit -> PATROL when no hostile; TOWN/SHOP stub cycle;
 *  - thresholds read from BotAiConfig (override moves the boundary);
 *  - malformed stimuli never throw.
 */
public class CombatFsmTest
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

	// Comfort builders --------------------------------------------------------
	static com.livingworlds.botai.layers.CombatStimulus.Builder peace()
	{
		return com.livingworlds.botai.layers.CombatStimulus.builder() // all-safe defaults
		;
	}

	static com.livingworlds.botai.layers.CombatStimulus.Builder hostile(boolean archer, int distance)
	{
		return peace().hostileNearby(true).hostileDistance(distance).isArcher(archer);
	}

	static com.livingworlds.botai.layers.CombatState step(com.livingworlds.botai.layers.CombatState cur, com.livingworlds.botai.layers.CombatStimulus s)
	{
		return com.livingworlds.botai.layers.L0CombatFsm.next(cur, s).state();
	}

	public static void main(String[] args)
	{
		final com.livingworlds.botai.layers.CombatState S = null; // readability alias (unused)
		final var IDLE = com.livingworlds.botai.layers.CombatState.IDLE;
		final var PATROL = com.livingworlds.botai.layers.CombatState.PATROL;
		final var ENGAGE = com.livingworlds.botai.layers.CombatState.ENGAGE;
		final var KITE = com.livingworlds.botai.layers.CombatState.KITE;
		final var FOCUS = com.livingworlds.botai.layers.CombatState.FOCUS_FIRE;
		final var HEAL = com.livingworlds.botai.layers.CombatState.HEAL_ALLY;
		final var RETREAT = com.livingworlds.botai.layers.CombatState.RETREAT;
		final var REGROUP = com.livingworlds.botai.layers.CombatState.REGROUP;
		final var RESPAWN = com.livingworlds.botai.layers.CombatState.RESPAWN_RUN;
		final var DEAD = com.livingworlds.botai.layers.CombatState.DEAD;
		final var TOWN = com.livingworlds.botai.layers.CombatState.TOWN;
		final var SHOP = com.livingworlds.botai.layers.CombatState.SHOP;

		// --- death absorbs everything ----------------------------------------
		for (var cur : new Object[]
		{
			ENGAGE, KITE, RETREAT, PATROL
		})
		{
			check("dead-from-" + cur, step((com.livingworlds.botai.layers.CombatState) cur, hostile(false, 100).isDead(true).build()) == DEAD, "DEAD expected");
		}
		check("dead-absorbs-retreat", step(RETREAT, peace().isDead(true).retreatSignal(true).build()) == DEAD, "DEAD outranks retreat");
		check("revive", step(DEAD, peace().build()) == RESPAWN, "DEAD -> RESPAWN_RUN");
		check("respawn-arrive", step(RESPAWN, peace().atSafePoint(true).build()) == PATROL, "RESPAWN_RUN -> PATROL at arrival");
		check("respawn-interrupted", step(RESPAWN, hostile(false, 200).build()) == ENGAGE, "RESPAWN_RUN -> ENGAGE on ambush");

		// --- retreat outranks engagement -------------------------------------
		check("retreat-signal", step(ENGAGE, peace().retreatSignal(true).build()) == RETREAT, "signal -> RETREAT");
		check("retreat-hp-boundary", step(ENGAGE, hostile(false, 100).selfHpPct(com.livingworlds.botai.config.BotAiConfig.RETREAT_HP_PCT).build()) == RETREAT, "selfHp == RETREAT_HP_PCT retreats (<=)");
		check("retreat-hp-above", step(ENGAGE, hostile(false, 100).selfHpPct(com.livingworlds.botai.config.BotAiConfig.RETREAT_HP_PCT + 1).build()) == ENGAGE, "above threshold fights on");
		check("retreat-arrive", step(RETREAT, peace().atSafePoint(true).build()) == REGROUP, "RETREAT -> REGROUP at safe point");
		check("retreat-hold", step(RETREAT, peace().build()) == RETREAT, "RETREAT holds until arrival");

		// --- regroup gate -----------------------------------------------------
		check("regroup-hold", step(REGROUP, peace().partyAliveCount(com.livingworlds.botai.config.BotAiConfig.REGROUP_MIN_ALIVE - 1).build()) == REGROUP, "below minimum regroups on");
		check("regroup-exit-fight", step(REGROUP, com.livingworlds.botai.config.BotAiConfig.REGROUP_MIN_ALIVE == 0 ? peace().hostileNearby(true).hostileDistance(999).build() : hostile(false, 999).partyAliveCount(com.livingworlds.botai.config.BotAiConfig.REGROUP_MIN_ALIVE).build()) == ENGAGE, "at minimum + hostile -> ENGAGE");
		check("regroup-exit-peace", step(REGROUP, peace().partyAliveCount(com.livingworlds.botai.config.BotAiConfig.REGROUP_MIN_ALIVE).build()) == PATROL, "at minimum, peace -> PATROL");

		// --- kite hysteresis (archer) ----------------------------------------
		final int kiteMin = com.livingworlds.botai.config.BotAiConfig.KITE_MIN_RANGE;
		final int kiteSafe = com.livingworlds.botai.config.BotAiConfig.KITE_SAFE_RANGE;
		check("kite-enter", step(ENGAGE, hostile(true, kiteMin - 1).build()) == KITE, "closer than KITE_MIN -> KITE");
		check("kite-boundary-engages", step(ENGAGE, hostile(true, kiteMin).build()) == ENGAGE, "at KITE_MIN stays ENGAGE (strict <)");
		check("kite-hold", step(KITE, hostile(true, kiteSafe - 1).build()) == KITE, "between MIN and SAFE keeps kiting");
		check("kite-exit", step(KITE, hostile(true, kiteSafe).build()) == ENGAGE, "at KITE_SAFE re-engages (>=)");
		check("melee-never-kites", step(ENGAGE, hostile(false, kiteMin - 1).build()) == ENGAGE, "non-archer does not kite");
		check("kite-peace-exit", step(KITE, peace().build()) == PATROL, "lost hostile -> PATROL");

		// --- heal hysteresis (healer) ----------------------------------------
		final int healStart = com.livingworlds.botai.config.BotAiConfig.HEAL_START_PCT;
		final int healStop = com.livingworlds.botai.config.BotAiConfig.HEAL_STOP_PCT;
		check("heal-enter", step(ENGAGE, hostile(false, 200).isHealer(true).partyLowestHpPct(healStart).build()) == HEAL, "ally at HEAL_START -> HEAL_ALLY (<=), heal outranks attack");
		check("heal-enter-above", step(ENGAGE, hostile(false, 200).isHealer(true).partyLowestHpPct(healStart + 1).build()) == ENGAGE, "above START keeps fighting");
		check("heal-hold", step(HEAL, hostile(false, 200).isHealer(true).partyLowestHpPct(healStop - 1).build()) == HEAL, "below STOP keeps healing");
		check("heal-exit-fight", step(HEAL, hostile(false, 200).isHealer(true).partyLowestHpPct(healStop).build()) == ENGAGE, "at STOP resumes fighting (>=)");
		check("heal-exit-peace", step(HEAL, peace().isHealer(true).partyLowestHpPct(healStop).build()) == PATROL, "at STOP in peace -> PATROL");
		check("nonhealer-ignores", step(ENGAGE, hostile(false, 200).partyLowestHpPct(healStart).build()) == ENGAGE, "non-healer ignores ally HP");

		// --- engagement modes --------------------------------------------------
		check("focus-fire", step(PATROL, peace().hostileNearby(true).hostileDistance(999).focusTargetPresent(true).build()) == FOCUS, "focus target -> FOCUS_FIRE");
		check("engage-plain", step(PATROL, hostile(false, 400).build()) == ENGAGE, "hostile -> ENGAGE");
		check("combat-peace-exit", step(ENGAGE, peace().build()) == PATROL, "no hostile -> PATROL");
		check("focus-peace-exit", step(FOCUS, peace().build()) == PATROL, "no hostile -> PATROL from FOCUS_FIRE");
		check("idle-to-patrol", step(IDLE, peace().build()) == PATROL, "IDLE defers to PvE (PATROL)");

		// --- town/shop stubs ---------------------------------------------------
		check("town-enter", step(PATROL, peace().inTown(true).build()) == TOWN, "peace in town -> TOWN");
		check("town-shop", step(TOWN, peace().inTown(true).shopDue(true).build()) == SHOP, "shop due -> SHOP");
		check("shop-done", step(SHOP, peace().inTown(true).build()) == TOWN, "shop finished -> TOWN");
		check("town-exit", step(TOWN, peace().build()) == PATROL, "left town -> PATROL");

		// --- actions ------------------------------------------------------------
		var t = com.livingworlds.botai.layers.L0CombatFsm.next(KITE, hostile(true, kiteMin - 1).build());
		check("action-kite", t.actions().contains(com.livingworlds.botai.layers.CombatAction.MOVE_AWAY), "KITE emits MOVE_AWAY: " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(RETREAT, peace().retreatSignal(true).build());
		check("action-retreat", t.actions().contains(com.livingworlds.botai.layers.CombatAction.MOVE_TO_SAFE), "RETREAT emits MOVE_TO_SAFE: " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(ENGAGE, hostile(false, 200).isHealer(true).partyLowestHpPct(healStart).build());
		check("action-heal", t.actions().contains(com.livingworlds.botai.layers.CombatAction.HEAL_LOWEST), "HEAL_ALLY emits HEAL_LOWEST: " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(PATROL, hostile(false, 400).focusTargetPresent(true).build());
		check("action-focus", t.actions().contains(com.livingworlds.botai.layers.CombatAction.ATTACK_TARGET), "FOCUS_FIRE emits ATTACK_TARGET: " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(RESPAWN, peace().build());
		check("action-respawn", t.actions().contains(com.livingworlds.botai.layers.CombatAction.RESPAWN_RUN), "RESPAWN_RUN emits RESPAWN_RUN: " + t.actions());

		// --- potions (appended in combat states) -------------------------------
		final int potHp = com.livingworlds.botai.config.BotAiConfig.POTION_HP_PCT;
		final int potMp = com.livingworlds.botai.config.BotAiConfig.POTION_MP_PCT;
		t = com.livingworlds.botai.layers.L0CombatFsm.next(ENGAGE, hostile(false, 200).selfHpPct(potHp).build());
		check("potion-hp-boundary", t.actions().contains(com.livingworlds.botai.layers.CombatAction.USE_HP_POTION), "HP == POTION_HP_PCT drinks (<=): " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(ENGAGE, hostile(false, 200).selfHpPct(potHp + 1).build());
		check("potion-hp-above", !t.actions().contains(com.livingworlds.botai.layers.CombatAction.USE_HP_POTION), "above threshold does not drink: " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(ENGAGE, hostile(false, 200).selfMpPct(potMp).build());
		check("potion-mp-boundary", t.actions().contains(com.livingworlds.botai.layers.CombatAction.USE_MP_POTION), "MP == POTION_MP_PCT drinks (<=): " + t.actions());
		t = com.livingworlds.botai.layers.L0CombatFsm.next(PATROL, peace().selfHpPct(1).build());
		check("potion-only-in-combat", !t.actions().contains(com.livingworlds.botai.layers.CombatAction.USE_HP_POTION), "PATROL (PvE defer) does not drink: " + t.actions());

		// --- config coupling: override moves the boundary ----------------------
		final int savedMin = com.livingworlds.botai.config.BotAiConfig.KITE_MIN_RANGE;
		try
		{
			com.livingworlds.botai.config.BotAiConfig.KITE_MIN_RANGE = savedMin + 200;
			check("config-override-kite", step(ENGAGE, hostile(true, savedMin + 100).build()) == KITE, "KITE_MIN raise widens kite window");
		}
		finally
		{
			com.livingworlds.botai.config.BotAiConfig.KITE_MIN_RANGE = savedMin;
		}

		// --- malformed stimulus never throws -----------------------------------
		try
		{
			com.livingworlds.botai.layers.L0CombatFsm.next(null, null);
			check("null-args", true, "");
		}
		catch (Throwable e)
		{
			check("null-args", false, "threw: " + e);
		}
		try
		{
			step(KITE, peace().hostileNearby(true).hostileDistance(-5).partyLowestHpPct(-1).partyAliveCount(-3).build());
			check("negative-stimulus", true, "");
		}
		catch (Throwable e)
		{
			check("negative-stimulus", false, "threw: " + e);
		}

		// --- per-bot map ---------------------------------------------------------
		com.livingworlds.botai.layers.L0CombatFsm fsm = new com.livingworlds.botai.layers.L0CombatFsm();
		check("map-default-idle", fsm.stateOf(42L) == IDLE, "unknown bot starts IDLE");
		fsm.step(42L, hostile(false, 200).build());
		check("map-steps", fsm.stateOf(42L) == ENGAGE, "bot 42 engaged");
		check("map-isolated", fsm.stateOf(43L) == IDLE, "bot 43 untouched");
		fsm.forget(42L);
		check("map-forget", fsm.stateOf(42L) == IDLE, "forgot bot restarts IDLE");

		System.out.println(_failures == 0 ? "CombatFsmTest OK (" + 0 + " failures)" : "CombatFsmTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
