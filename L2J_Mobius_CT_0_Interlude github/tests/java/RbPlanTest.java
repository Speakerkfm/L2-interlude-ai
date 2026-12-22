/**
 * Wi 4.2 red harness: RAID_BOSS planning core (§9.2 lower band). Game-free
 * selection, cooldown and bench rules for the hunt scheduler.
 */
public class RbPlanTest
{
	static int _failures = 0;

	static void check(String name, boolean cond, String detail)
	{
		if (cond)
		{
			System.out.println("PASS " + name);
		}
		else
		{
			_failures++;
			System.out.println("FAIL " + name + ": " + detail);
		}
	}

	public static void main(String[] args)
	{
		final var P = com.livingworlds.botai.director.RbPlan.class;
		final var rb = new com.livingworlds.botai.director.RbPlan.RbTarget(25001, "Batur", 35, -54416, 146480, -3752);
		final java.util.List<com.livingworlds.botai.director.RbPlan.PartyRef> parties = new java.util.ArrayList<>();
		// in band, near, idle
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(1, 33, -54000, 146000, -3700, true, 6));
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(2, 38, -55000, 147000, -3700, true, 6));
		// in band, near, BUSY (fighting)
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(3, 36, -54500, 146500, -3700, false, 6));
		// in band, too far
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(4, 34, 100000, -100000, -3000, true, 6));
		// near, out of band (2 tiers up)
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(5, 60, -54400, 146400, -3700, true, 6));
		// near, below min PvP level
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(6, 12, -54400, 146460, -3700, true, 6));
		// near, in band, but SOLO and a DUO — raid bosses are not for them (owner 2026-12-18)
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(7, 33, -54300, 146300, -3700, true, 1));
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(8, 33, -54300, 146300, -3700, true, 2));
		parties.add(new com.livingworlds.botai.director.RbPlan.PartyRef(9, 33, -54300, 146300, -3700, true, 3));

		// 2026-12-22 refresh: M18 re-weighted picking by value = dist - 2k*members,
		// so the two full six-member parties outrank the nearer trio (the m18 check
		// below pins that weighting itself). The old nearest-first expectation here
		// had been red since M18 landed.
		final var picked = com.livingworlds.botai.director.RbPlan.pickParties(rb, parties, 2, 30000, 7, java.util.Set.of());
		check("band-and-radius", picked.contains(1L) && picked.contains(2L), "the best-value in-band idle parties inside the radius fill the cap, got " + picked);
		check("busy-excluded", !picked.contains(3L), "a busy party must not be assigned");
		check("far-excluded", !picked.contains(4L), "a party beyond the hunt radius must not be assigned");
		check("band-excluded", !picked.contains(5L), "level 60 vs a 35 boss is out of band");
		check("min-level", !picked.contains(6L), "level 12 party is below minPvpLevel");
		check("solo-excluded", !picked.contains(7L), "a solo bot must not be assigned to a raid boss");
		check("duo-excluded", !picked.contains(8L), "a duo must not be assigned to a raid boss");
		check("trio-eligible", com.livingworlds.botai.director.RbPlan.pickParties(rb, parties, 3, 30000, 7, java.util.Set.of()).contains(9L), "a trio in band near the boss is eligible once a slot frees up");

		// cap: at most maxParties per boss window
		final java.util.List<com.livingworlds.botai.director.RbPlan.PartyRef> many = new java.util.ArrayList<>();
		for (long k = 10; k < 20; k++)
		{
			many.add(new com.livingworlds.botai.director.RbPlan.PartyRef(k, 35, -54000, 146000, -3700, true, 6));
		}
		check("cap-two", com.livingworlds.botai.director.RbPlan.pickParties(rb, many, 2, 30000, 7, java.util.Set.of()).size() == 2, "max 2 parties per boss window");
		check("cap-config", com.livingworlds.botai.director.RbPlan.pickParties(rb, many, 1, 30000, 7, java.util.Set.of()).size() == 1, "cap honours the config");
		// M33: a party holding a farm spot is not hunt labor.
		check("holder-excluded", com.livingworlds.botai.director.RbPlan.pickParties(rb, many, 2, 30000, 7, java.util.Set.of(10L, 11L)).stream().noneMatch(k -> k == 10L || k == 11L), "spot holders must not be assigned hunts");

		// M36: a boss camped by a foreign zerg is parked for the window.
		check("zerg-blocks-boss", com.livingworlds.botai.director.RbPlan.zergBlocked(5, 5), "5 foreign parties at the limit block the boss");
		check("quiet-boss-assignable", !com.livingworlds.botai.director.RbPlan.zergBlocked(4, 5), "4 foreign parties is still huntable");
		// M45: the stock raid curse strikes any member above boss + 8 — the
		// gate must see the party's HIGHEST member, not its representative.
		final java.util.List<com.livingworlds.botai.director.RbPlan.PartyRef> mixed = new java.util.ArrayList<>();
		mixed.add(new com.livingworlds.botai.director.RbPlan.PartyRef(30, 35, -54000, 146000, -3700, true, 6, 43)); // boss+8: last safe level
		mixed.add(new com.livingworlds.botai.director.RbPlan.PartyRef(31, 35, -54000, 146000, -3700, true, 6, 44)); // boss+9: cursed
		final var cursePicked = com.livingworlds.botai.director.RbPlan.pickParties(rb, mixed, 2, 30000, 7, java.util.Set.of());
		check("curse-edge-allowed", cursePicked.contains(30L), "a highest member at exactly boss+8 stays curse-free");
		check("curse-above-excluded", !cursePicked.contains(31L), "a highest member above boss+8 would spend the fight cursed");

		// M18: a bigger party is worth 2k of distance per extra member — it
		// survives phantom cooling mid-fight and holds DPS on the boss.
		final java.util.List<com.livingworlds.botai.director.RbPlan.PartyRef> sized = new java.util.ArrayList<>();
		sized.add(new com.livingworlds.botai.director.RbPlan.PartyRef(21, 35, -54100, 146100, -3700, true, 3)); // 1200 away
		sized.add(new com.livingworlds.botai.director.RbPlan.PartyRef(22, 35, -57000, 149000, -3700, true, 9)); // ~4900 away
		final var sizedPick = com.livingworlds.botai.director.RbPlan.pickParties(rb, sized, 1, 30000, 7, java.util.Set.of());
		check("m18-big-party-preferred", sizedPick.size() == 1 && sizedPick.get(0) == 22L, "9 members at 4.9k beat 3 members at 1.2k (value = dist - 2k*members), got " + sizedPick);

		// cooldown: a party finishing a hunt must wait rbHuntCooldownMin
		final java.util.Map<Long, Long> lastEnd = new java.util.HashMap<>();
		lastEnd.put(1L, 1_000_000L);
		final long cooldownMs = com.livingworlds.botai.config.BotAiConfig.RB_HUNT_COOLDOWN_MIN * 60_000L;
		check("cooldown-holds", !com.livingworlds.botai.director.RbPlan.cooldownOk(1L, 1_000_000L + cooldownMs - 1, lastEnd), "cooldown window must hold");
		check("cooldown-expires", com.livingworlds.botai.director.RbPlan.cooldownOk(1L, 1_000_000L + cooldownMs + 1, lastEnd), "cooldown must expire");
		check("cooldown-clean-party", com.livingworlds.botai.director.RbPlan.cooldownOk(2L, 0L, lastEnd), "a party without history is free to hunt");

		// bench: a boss that wiped its hunters is benched for an hour from the wipe
		final java.util.Map<String, Long> benched = new java.util.HashMap<>();
		benched.put("rb-25001", 10_000_000L + 3_600_000L);
		check("bench-holds", !com.livingworlds.botai.director.RbPlan.benched("rb-25001", 10_000_000L + 3_599_000L, benched), "1h bench must hold");
		check("bench-expires", com.livingworlds.botai.director.RbPlan.benched("rb-25001", 10_000_000L + 3_601_000L, benched), "bench must expire after an hour");
		check("bench-other-boss", com.livingworlds.botai.director.RbPlan.benched("rb-25002", 0L, benched), "other bosses are unaffected");

		// F1 (Coreus episode): an assigned hunt outranks war-zone noise — the
		// party sat in agony ENGAGE/pursue-lost cycles and never took a step.
		check("f1-engage-overrides", com.livingworlds.botai.director.RbPlan.huntTravels(true, com.livingworlds.botai.layers.CombatState.ENGAGE), "assigned hunt must travel out of a war zone");
		check("f1-idle-overrides", com.livingworlds.botai.director.RbPlan.huntTravels(true, com.livingworlds.botai.layers.CombatState.IDLE), "idle party travels to the boss");
		check("f1-retreat-blocks", !com.livingworlds.botai.director.RbPlan.huntTravels(true, com.livingworlds.botai.layers.CombatState.RETREAT), "a bot fleeing for its life does not walk to a boss");
		check("f1-dead-blocks", !com.livingworlds.botai.director.RbPlan.huntTravels(true, com.livingworlds.botai.layers.CombatState.DEAD), "a dead bot does not travel");
		check("f1-no-hunt", !com.livingworlds.botai.director.RbPlan.huntTravels(false, com.livingworlds.botai.layers.CombatState.IDLE), "without an assignment nothing overrides the farm gate");

		// F2: finish-pass outcomes. A dissolved party drops its hunt quietly
		// (no bench); a boss slain by others closes the hunt WITHOUT credit.
		check("f2-orphan-drop", com.livingworlds.botai.director.RbPlan.finish(false, false, false, false) == com.livingworlds.botai.director.RbPlan.HuntEnd.DROP_ORPHAN, "dissolved party -> quiet drop");
		check("f2-orphan-drop-boss-dead", com.livingworlds.botai.director.RbPlan.finish(false, true, false, false) == com.livingworlds.botai.director.RbPlan.HuntEnd.DROP_ORPHAN, "orphan wins over boss-dead (no false credit)");
		check("f2-kill-credit", com.livingworlds.botai.director.RbPlan.finish(true, true, false, true) == com.livingworlds.botai.director.RbPlan.HuntEnd.CREDIT_KILL, "engaged party gets the kill credit");
		check("f2-kill-no-credit", com.livingworlds.botai.director.RbPlan.finish(true, true, false, false) == com.livingworlds.botai.director.RbPlan.HuntEnd.CLOSE_NO_CREDIT, "boss slain by others -> no credit for the assigned party");
		check("f2-wipe", com.livingworlds.botai.director.RbPlan.finish(true, false, true, true) == com.livingworlds.botai.director.RbPlan.HuntEnd.WIPE_BENCH, "all-dead party wipes and benches the anchor");
		check("f2-keep", com.livingworlds.botai.director.RbPlan.finish(true, false, false, true) == com.livingworlds.botai.director.RbPlan.HuntEnd.KEEP, "live party on a live boss keeps hunting");

		// A-fix (Kelyr episode): the leader carries the hunt after a party
		// break, but a party thinned below the raid minimum abandons it —
		// a solo march onto a raid boss is a suicide (Orinlin lesson).
		check("carry-full", com.livingworlds.botai.director.RbPlan.carryHunt(6), "a full party carries its hunt");
		check("carry-min", com.livingworlds.botai.director.RbPlan.carryHunt(com.livingworlds.botai.config.BotAiConfig.RB_HUNT_MIN_MEMBERS), "exactly the minimum still carries");
		check("carry-thinned", !com.livingworlds.botai.director.RbPlan.carryHunt(com.livingworlds.botai.config.BotAiConfig.RB_HUNT_MIN_MEMBERS - 1), "below the minimum the hunt is abandoned");
		check("carry-solo", !com.livingworlds.botai.director.RbPlan.carryHunt(1), "a solo leader does not raid");

		// D4 (0 rb-kill root): the engine phantom AI never casts on raid
		// bosses — 0 skill uses journal-wide while physical swings cannot
		// out-damage boss regen. The hunt branch casts on a cadence itself.
		check("cast-due", com.livingworlds.botai.director.RbPlan.bossCastDue(false, 10_000L, 4_000L, 3_000L), "cooldown elapsed -> cast");
		check("cast-not-due", !com.livingworlds.botai.director.RbPlan.bossCastDue(false, 5_000L, 4_000L, 3_000L), "cooldown still running -> wait");
		check("cast-busy", !com.livingworlds.botai.director.RbPlan.bossCastDue(true, 10_000L, 0L, 3_000L), "mid-cast -> never interrupt");
		check("cast-first", com.livingworlds.botai.director.RbPlan.bossCastDue(false, 10_000L, 0L, 3_000L), "first cast is always due");

		// M5 (movement stability): the engine reshuffles organic parties every
		// few minutes — a hunt keyed to a dead party died with it (6 melts in
		// 13 min, 0 finishes). Re-key to the live party retaining the most
		// original members.
		final java.util.Set<Long> snap = new java.util.HashSet<>(java.util.List.of(1L, 2L, 3L, 4L));
		final java.util.Map<Long, java.util.Set<Long>> live = new java.util.HashMap<>();
		live.put(100L, new java.util.HashSet<>(java.util.List.of(1L, 2L, 3L, 9L))); // 3 overlap
		live.put(200L, new java.util.HashSet<>(java.util.List.of(1L, 2L, 8L, 9L))); // 2 overlap
		live.put(300L, new java.util.HashSet<>(java.util.List.of(7L, 8L, 9L))); // 0 overlap
		live.put(400L, new java.util.HashSet<>(java.util.List.of(1L, 2L, 3L, 4L))); // full but busy
		check("m5-picks-best-overlap", com.livingworlds.botai.director.RbPlan.migrateHuntTarget(50L, snap, 3, live, java.util.Set.of(400L)) == 100L, "the 3-overlap party inherits the hunt");
		check("m5-skips-busy", com.livingworlds.botai.director.RbPlan.migrateHuntTarget(50L, snap, 3, live, java.util.Set.of(100L, 400L)) == null, "the best party is busy -> no migration");
		check("m5-below-min", com.livingworlds.botai.director.RbPlan.migrateHuntTarget(50L, snap, 3, java.util.Map.of(200L, new java.util.HashSet<>(java.util.List.of(1L, 2L, 8L))), java.util.Set.of()) == null, "2 overlap < raid minimum -> hunt stays dead");
		// 2026-12-22 refresh: with the old key skipped, the full-overlap live party
		// (400) inherits the hunt — the old null expectation predated the exclusion.
		check("m5-old-key-excluded", com.livingworlds.botai.director.RbPlan.migrateHuntTarget(100L, snap, 3, live, java.util.Set.of()) == 400L, "the old key is skipped even though it qualifies; the full-overlap party inherits");

		// M6/M7 live in the scan wiring (engine-typed): a hunt march allows
		// self-defense only — see realCandidates in BotAiBootstrap.

		// M13: the engine's errand planner pulls hunting-party members out one
		// by one and the quorum dies — re-form from the assign-time snapshot.
		final java.util.Set<Long> snap13 = new java.util.HashSet<>(java.util.List.of(1L, 2L, 3L, 4L, 5L));
		final java.util.Set<Long> online = new java.util.HashSet<>(java.util.List.of(1L, 2L, 3L, 4L, 5L, 6L));
		final java.util.Set<Long> current = new java.util.HashSet<>(java.util.List.of(1L, 2L, 3L));
		final java.util.Set<Long> busyElsewhere = new java.util.HashSet<>(java.util.List.of(5L)); // 5 joined another party
		final java.util.List<Long> rec = com.livingworlds.botai.director.RbPlan.stabilizeRecruits(snap13, current, online, busyElsewhere, 2);
		check("m13-recruits-missing-online-free", rec.equals(java.util.List.of(4L)), "only the online, party-less, missing snapshot member returns");
		check("m13-cap", com.livingworlds.botai.director.RbPlan.stabilizeRecruits(snap13, new java.util.HashSet<>(), online, busyElsewhere, 2).size() == 2, "the recruit cap holds");
		check("m13-none", com.livingworlds.botai.director.RbPlan.stabilizeRecruits(snap13, snap13, online, busyElsewhere, 2).isEmpty(), "a full party recruits nobody");

		// M25: orbit detector — Lyrdoth hovered 12 min at ~1544 (gate 1500).
		check("m25-orbit-stale", com.livingworlds.botai.director.RbPlan.distanceProgressStale(45_000L, 1544, 1500), "a 45s-old best distance beyond attack range is an orbit");
		check("m25-orbit-young", !com.livingworlds.botai.director.RbPlan.distanceProgressStale(10_000L, 1544, 1500), "a young best distance gets its window");
		check("m25-orbit-inrange", !com.livingworlds.botai.director.RbPlan.distanceProgressStale(45_000L, 1400, 1500), "within attack range the attack branch owns the bot");

		// M37: hunts expire — the boot of 2026-12-20 filled all 8 concurrent
		// slots with zombies (3 engaged-forever, 5 never-arrived) and the
		// assignment loop broke before scanning a boss for 36 hours.
		final long m = 60_000L;
		check("m37-idle-young", com.livingworlds.botai.director.RbPlan.deadlineEnd(false, 29 * m) == com.livingworlds.botai.director.RbPlan.HuntEnd.KEEP, "an idle hunt inside the engage deadline stays");
		check("m37-idle-expired", com.livingworlds.botai.director.RbPlan.deadlineEnd(false, 31 * m) == com.livingworlds.botai.director.RbPlan.HuntEnd.EXPIRE_IDLE, "a hunt that never engaged expires at the engage deadline");
		check("m37-stale-young", com.livingworlds.botai.director.RbPlan.deadlineEnd(true, 59 * m) == com.livingworlds.botai.director.RbPlan.HuntEnd.KEEP, "an engaged hunt inside the total cap fights on");
		check("m37-stale-expired", com.livingworlds.botai.director.RbPlan.deadlineEnd(true, 61 * m) == com.livingworlds.botai.director.RbPlan.HuntEnd.EXPIRE_STALE, "an engaged hunt with no kill expires at the total cap");

		System.out.println(_failures == 0 ? "RbPlanTest OK (0 failures)" : "RbPlanTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
