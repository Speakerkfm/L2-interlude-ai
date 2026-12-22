/**
 * R2 harness: the raid-hunt lifecycle ledger (director/RbHuntLedger), extracted
 * from BotAiBootstrap.rbHuntTick. Every case below is a closed live-stand
 * episode: F2 (orphan/credit/no-credit/wipe), M5 (migration by member
 * overlap), M9 (eager re-key), M33 (rejoin backoff), M37 (idle/stale expiry,
 * bench durations, late kill still credited). Convention: standalone main(),
 * exit 0 = pass (tests/run_all.sh).
 */
public class RbHuntLedgerTest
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

	static final long NOW = 1_000_000L;
	static final long MIN = 60_000L;
	static final int MIN_MEMBERS = com.livingworlds.botai.config.BotAiConfig.RB_HUNT_MIN_MEMBERS;

	static com.livingworlds.botai.director.Hunt hunt(String anchorKey, long assignedAt)
	{
		return new com.livingworlds.botai.director.Hunt(25001, anchorKey, "Batur", 35, -54416, 146480, -3752, false, java.util.Set.of(101L, 102L, 103L), assignedAt);
	}

	static com.livingworlds.botai.director.RbHuntLedger.End end(com.livingworlds.botai.director.RbHuntLedger ledger, long key, boolean seen, boolean bossDead, boolean allDead)
	{
		return ledger.end(key, hunt("rb-25001", NOW), seen, bossDead, allDead, NOW, java.util.Map.of());
	}

	static com.livingworlds.botai.director.RbPlan.RbTarget target(int bossId)
	{
		return new com.livingworlds.botai.director.RbPlan.RbTarget(bossId, "Batur", 35, -54416, 146480, -3752);
	}

	static java.util.Map<Long, com.livingworlds.botai.director.RbPlan.PartyRef> refs(long... keys)
	{
		final java.util.Map<Long, com.livingworlds.botai.director.RbPlan.PartyRef> m = new java.util.HashMap<>();
		for (long k : keys)
		{
			m.put(Long.valueOf(k), new com.livingworlds.botai.director.RbPlan.PartyRef(k, 35, -54000, 146000, -3700, true, 6));
		}
		return m;
	}

	static java.util.List<com.livingworlds.botai.director.RbHuntLedger.Assignment> assignOn(com.livingworlds.botai.director.RbHuntLedger ledger, String anchorKey, long now, long... keys)
	{
		final int bossId = Integer.parseInt(anchorKey.substring(anchorKey.indexOf('-') + 1));
		return ledger.assign(now, target(bossId), anchorKey, false, 2, 30000, refs(keys), liveSnapshot(keys), java.util.Set.of());
	}

	static java.util.Map<Long, java.util.Set<Long>> liveSnapshot(long... keys)
	{
		final java.util.Map<Long, java.util.Set<Long>> live = new java.util.HashMap<>();
		for (long k : keys)
		{
			live.put(Long.valueOf(k), new java.util.HashSet<>(java.util.List.of(101L, 102L, 103L, 104L, 105L, 106L)));
		}
		return live;
	}

	static long onlyParty(java.util.List<com.livingworlds.botai.director.RbHuntLedger.Assignment> list)
	{
		return list.size() == 1 ? list.get(0).partyKey() : -1L;
	}

	public static void main(String[] args)
	{
		final long cooldownMs = com.livingworlds.botai.config.BotAiConfig.RB_HUNT_COOLDOWN_MIN * MIN;
		final long idleDeadline = com.livingworlds.botai.config.BotAiConfig.RB_HUNT_ENGAGE_DEADLINE_MIN * MIN;
		final long totalCap = com.livingworlds.botai.config.BotAiConfig.RB_HUNT_TOTAL_CAP_MIN * MIN;

		// --- F2 finish matrix (one ledger per case - engagement state must not leak) ---
		final com.livingworlds.botai.director.RbHuntLedger orphan = new com.livingworlds.botai.director.RbHuntLedger();
		check("f2-orphan-drop", end(orphan, 100L, false, false, false).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.DROP_ORPHAN && orphan.huntOf(100L) == null, "a dissolved party drops its hunt quietly");
		check("f2-orphan-beats-boss-dead", end(orphan, 100L, false, true, false).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.DROP_ORPHAN, "orphan wins over boss-dead (no false credit)");
		final com.livingworlds.botai.director.RbHuntLedger credit = new com.livingworlds.botai.director.RbHuntLedger();
		credit.tryEngage(100L);
		check("f2-kill-credit", end(credit, 100L, true, true, false).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.CREDIT_KILL, "an engaged party on a dead boss gets the credit");
		check("f2-no-credit", end(new com.livingworlds.botai.director.RbHuntLedger(), 100L, true, true, false).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.CLOSE_NO_CREDIT, "boss slain without engagement closes without credit");
		check("f2-wipe", end(new com.livingworlds.botai.director.RbHuntLedger(), 100L, true, false, true).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.WIPE_BENCH, "an all-dead party wipes");
		check("f2-keep", end(new com.livingworlds.botai.director.RbHuntLedger(), 100L, true, false, false).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.KEEP, "a live party on a live boss keeps hunting");

		// --- M37 expiry ---------------------------------------------------------
		final com.livingworlds.botai.director.RbHuntLedger idle = new com.livingworlds.botai.director.RbHuntLedger();
		check("m37-idle-young", idle.end(100L, hunt("rb-25001", NOW - idleDeadline + MIN), true, false, false, NOW, java.util.Map.of()).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.KEEP, "an idle hunt inside the engage deadline stays");
		check("m37-idle-expired", idle.end(100L, hunt("rb-25002", NOW - idleDeadline - MIN), true, false, false, NOW, java.util.Map.of()).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.EXPIRE_IDLE, "a march that never engaged expires at the deadline (zombie-slot fix)");
		check("m37-idle-bench-10min", assignOn(idle, "rb-25002", NOW + 9 * MIN, 1L).isEmpty() && !assignOn(idle, "rb-25002", NOW + 11 * MIN, 1L).isEmpty(), "an idle expiry benches the boss 10min, not 1h");
		final com.livingworlds.botai.director.RbHuntLedger lateKill = new com.livingworlds.botai.director.RbHuntLedger();
		lateKill.put(100L, hunt("rb-25003", NOW - totalCap - MIN));
		lateKill.tryEngage(100L);
		check("m37-late-kill-credited", lateKill.end(100L, lateKill.huntOf(100L), true, true, false, NOW, java.util.Map.of()).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.CREDIT_KILL, "a 61-minute kill still gets credit - expiry only when no event won");
		final com.livingworlds.botai.director.RbHuntLedger stale = new com.livingworlds.botai.director.RbHuntLedger();
		stale.put(100L, hunt("rb-25004", NOW - totalCap - MIN));
		stale.tryEngage(100L);
		check("m37-stale-expired", stale.end(100L, stale.huntOf(100L), true, false, false, NOW, java.util.Map.of()).outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.EXPIRE_STALE, "an engaged hour-long fight without a kill expires at the total cap");
		check("m37-stale-bench-1h", assignOn(stale, "rb-25004", NOW + 59 * MIN, 1L).isEmpty() && !assignOn(stale, "rb-25004", NOW + 61 * MIN, 1L).isEmpty(), "a stale expiry benches the boss 1h");

		// --- cooldown bookkeeping (CREDIT/WIPE set it, CLOSE does not) ------------
		final com.livingworlds.botai.director.RbHuntLedger cooldown = new com.livingworlds.botai.director.RbHuntLedger();
		cooldown.put(1L, hunt("rb-70", NOW - MIN));
		cooldown.tryEngage(1L);
		cooldown.end(1L, cooldown.huntOf(1L), true, true, false, NOW, java.util.Map.of());
		check("cooldown-set-on-kill", assignOn(cooldown, "rb-70", NOW + 1000L, 1L).isEmpty() && !assignOn(cooldown, "rb-70", NOW + cooldownMs + 2000L, 1L).isEmpty(), "a credited party waits the hunt cooldown, then hunts again");
		final com.livingworlds.botai.director.RbHuntLedger noCooldown = new com.livingworlds.botai.director.RbHuntLedger();
		noCooldown.put(1L, hunt("rb-9", NOW - MIN));
		noCooldown.end(1L, noCooldown.huntOf(1L), true, true, false, NOW, java.util.Map.of());
		check("cooldown-not-set-on-close", !assignOn(noCooldown, "rb-9", NOW + 2000L, 1L).isEmpty(), "a no-credit close never puts the party on cooldown");

		// --- M5 migration by member overlap -------------------------------------
		final java.util.Set<Long> snapshot = new java.util.HashSet<>();
		final java.util.Set<Long> core = new java.util.HashSet<>();
		for (long id = 1; id <= MIN_MEMBERS + 1; id++)
		{
			snapshot.add(Long.valueOf(id));
			if (id <= MIN_MEMBERS)
			{
				core.add(Long.valueOf(id));
			}
		}
		final java.util.Map<Long, java.util.Set<Long>> live = new java.util.HashMap<>();
		live.put(500L, new java.util.HashSet<>(core)); // keeps the whole core
		live.put(600L, new java.util.HashSet<>(java.util.List.of(901L, 902L, 903L))); // no overlap
		final com.livingworlds.botai.director.RbHuntLedger migrating = new com.livingworlds.botai.director.RbHuntLedger();
		migrating.put(100L, new com.livingworlds.botai.director.Hunt(25001, "rb-25001", "Batur", 35, 0, 0, 0, false, snapshot, NOW - 5 * MIN));
		final com.livingworlds.botai.director.RbHuntLedger.End mig = migrating.end(100L, migrating.huntOf(100L), false, false, false, NOW, live);
		check("m5-migrates-to-core", mig.outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.MIGRATE && mig.migrateTo().longValue() == 500L, "a dissolved party hands the hunt to the live core, got " + mig);
		check("m5-old-key-lingers-one-pass", migrating.huntOf(100L) != null, "the deferred apply keeps the old key until the next pass (preserved quirk)");
		migrating.put(mig.migrateTo().longValue(), migrating.huntOf(100L));
		check("m5-new-key-carries", migrating.huntOf(500L) != null && migrating.active(500L), "the migration target now carries the hunt");
		final com.livingworlds.botai.director.RbHuntLedger busyTarget = new com.livingworlds.botai.director.RbHuntLedger();
		busyTarget.put(100L, new com.livingworlds.botai.director.Hunt(25001, "rb-25001", "Batur", 35, 0, 0, 0, false, new java.util.HashSet<>(snapshot), NOW));
		busyTarget.put(500L, hunt("rb-25005", NOW));
		final com.livingworlds.botai.director.RbHuntLedger.End noMig = busyTarget.end(100L, busyTarget.huntOf(100L), false, false, false, NOW, live);
		check("m5-busy-target-not-chosen", noMig.outcome() == com.livingworlds.botai.director.RbHuntLedger.End.Outcome.DROP_ORPHAN && busyTarget.huntOf(100L) == null, "a busy best-overlap party means a quiet drop");

		// --- M9 eager re-key (adapter path) --------------------------------------
		final com.livingworlds.botai.director.RbHuntLedger rekey = new com.livingworlds.botai.director.RbHuntLedger();
		final com.livingworlds.botai.director.Hunt carried = hunt("rb-25001", NOW);
		rekey.put(100L, carried);
		rekey.tryEngage(100L);
		check("m9-rekey", rekey.rekey(100L, 500L, carried) && rekey.huntOf(100L) == null && rekey.huntOf(500L) == carried && !rekey.engaged(100L), "an eager re-key moves the hunt and clears engagement at once");
		check("m9-rekey-misses", !rekey.rekey(999L, 777L, carried), "re-keying a key that carries nothing fails");

		// --- engagement is once ---------------------------------------------------
		final com.livingworlds.botai.director.RbHuntLedger engage = new com.livingworlds.botai.director.RbHuntLedger();
		check("engage-once", engage.tryEngage(100L) && !engage.tryEngage(100L) && engage.engaged(100L), "first contact marks engage exactly once");

		// --- M33 rejoin backoff ---------------------------------------------------
		final com.livingworlds.botai.director.RbHuntLedger backoff = new com.livingworlds.botai.director.RbHuntLedger();
		check("m33-two-fails-allowed", !backoff.noteRejoinFailed(7L, NOW) && !backoff.noteRejoinFailed(7L, NOW + 1000L), "two silent join failures are still tolerated");
		check("m33-third-fail-backs-off", backoff.noteRejoinFailed(7L, NOW + 2000L) && backoff.rejoinBlocked(7L, NOW + 2000L + 299_000L) && !backoff.rejoinBlocked(7L, NOW + 2000L + 301_000L), "the third failure backs the recruit off for 5min");
		backoff.noteRejoinFailed(8L, NOW);
		backoff.noteRejoinOk(8L);
		check("m33-ok-resets-streak", !backoff.noteRejoinFailed(8L, NOW) && !backoff.noteRejoinFailed(8L, NOW), "a successful re-join resets the failure streak");

		// --- assign filtering -----------------------------------------------------
		final com.livingworlds.botai.director.RbHuntLedger busyParty = new com.livingworlds.botai.director.RbHuntLedger();
		busyParty.put(1L, hunt("rb-77", NOW));
		check("assign-skips-active", onlyParty(assignOn(busyParty, "rb-88", NOW, 1L, 2L)) == 2L, "a party with a live hunt is not assignable, got " + assignOn(busyParty, "rb-88", NOW, 1L, 2L));
		final com.livingworlds.botai.director.RbHuntLedger cooled = new com.livingworlds.botai.director.RbHuntLedger();
		cooled.put(1L, hunt("rb-99", NOW - MIN));
		cooled.end(1L, cooled.huntOf(1L), true, false, true, NOW, java.util.Map.of()); // wipe -> cooldown (bench is on rb-99, not rb-88)
		check("assign-skips-cooldown", onlyParty(assignOn(cooled, "rb-88", NOW, 1L, 2L)) == 2L, "a party on hunt cooldown is not assignable");
		final java.util.List<com.livingworlds.botai.director.RbHuntLedger.Assignment> two = assignOn(new com.livingworlds.botai.director.RbHuntLedger(), "rb-66", NOW, 1L, 2L);
		check("assign-slots", two.size() == 2 && two.get(0).slotOnBoss() == 1 && two.get(1).slotOnBoss() == 2, "slots number 1..n for the single/contested log suffix, got " + two);
		final com.livingworlds.botai.director.RbHuntLedger halfFull = new com.livingworlds.botai.director.RbHuntLedger();
		halfFull.put(5L, new com.livingworlds.botai.director.Hunt(66, "rb-66", "Batur", 35, 0, 0, 0, false, java.util.Set.of(), NOW));
		check("assign-cap-per-boss", assignOn(halfFull, "rb-66", NOW, 1L, 2L).size() == 1, "one existing hunt on the boss leaves one slot of the cap 2");
		final com.livingworlds.botai.director.RbHuntLedger.Assignment snap = assignOn(new com.livingworlds.botai.director.RbHuntLedger(), "rb-55", NOW, 1L).get(0);
		check("assign-snapshots-members", snap.hunt().members().size() == 6 && snap.hunt().assignedAt() == NOW && snap.hunt().anchorKey().equals("rb-55"), "assignment snapshots the live members and stamps the time");
		check("assign-missing-snapshot-empty", new com.livingworlds.botai.director.RbHuntLedger().assign(NOW, target(44), "rb-44", false, 2, 30000, refs(9L), java.util.Map.of(), java.util.Set.of()).get(0).hunt().members().isEmpty(), "no live snapshot means an empty member set (legacy entry)");
		check("epic-anchor-key-survives", new com.livingworlds.botai.director.RbHuntLedger().assign(NOW, target(29001), "epic-29001", true, 2, 30000, refs(1L), java.util.Map.of(), java.util.Set.of()).get(0).hunt().anchorKey().equals("epic-29001"), "epic hunts key as epic-<id>, not RbTarget's rb-<id>");

		System.out.println(_failures == 0 ? "RbHuntLedgerTest OK (0 failures)" : "RbHuntLedgerTest FAILED (" + _failures + ")");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}
}
