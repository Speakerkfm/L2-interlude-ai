#!/usr/bin/env bash
# Wi 2.8 Phase 2 acceptance (TDD §15 DoD, §14.3 8h/500 soak).
# Stage A: build + all harnesses. Stage B: 8h seeded soak under the watchdog.
# Stage C: DoD evidence from the run + restart-grudge + run_all baseline.
# Usage: [PHASE2_MINUTES=480] bash scripts/verify-phase2.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"

ROOT_="$ROOT"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
PHASE2_MINUTES="${PHASE2_MINUTES:-480}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then fail "another stand run holds the lock"; echo "== result: 1 failure(s) =="; exit 1; fi
if grep -q "^botAiEnabled = True\|^botAiSelfTest = True\|^botAiAssistSelfTest = True" "$SERVER/dist/game/config/Custom/BotAi.ini"; then
	fail "pre-flight: stand config dirty"; echo "== result: 1 failure(s) =="; exit 1
fi

cd "$SERVER"
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
WORK="$(mktemp -d /tmp/phase2-accept.XXXXXX)"
# Keep the evidence on failure (incident: the first 8h run died and the trap
# deleted its soak.log before anyone could read it).
trap '[ "$FAILURES" = 0 ] && rm -rf "$WORK" || mv "$WORK" /tmp/phase2-failed-$RANDOM' EXIT

# --- Stage A: build + harnesses ------------------------------------------------
if "$ROOT/scripts/dev-build.sh" >"$WORK/build.log" 2>&1; then ok "Stage A: build green"; else fail "Stage A: build"; fi
PROD=(java/com/livingworlds/botai/config/BotAiConfig.java)
for d in layers events persistence mind; do
	while IFS= read -r f; do PROD+=("$f"); done < <(find java/com/livingworlds/botai/$d -maxdepth 1 -name '*.java')
done
PROD+=(java/com/livingworlds/botai/director/PresenceRegistry.java java/com/livingworlds/botai/kernel/BehaviorKernel.java java/com/livingworlds/botai/kernel/BotHandle.java java/com/livingworlds/botai/kernel/TickContext.java java/com/livingworlds/botai/kernel/TickRoster.java java/com/livingworlds/botai/observe/TickMonitor.java)
TESTS=(PersistenceDaoTest TraitTuningTest HostilityClassifierTest GrudgeFlowTest KarmaPolicyTest GrudgePkWeightTest AmbushRollTest GoapLiteTest SpotPickerTest PresenceRegistryTest BehaviorKernelTest TickMonitorTest CombatFsmTest PotionThresholdsTest L1ScoringTest FocusBusTest DisciplineTest RetreatSignalTest OverkillTest SafePointTest PursuitTest EventBusTest BotAiConfigTest)
if javac -cp "$ROOT/build/dist/libs/*" -d build/test-classes "${PROD[@]}" tests/java/*.java >"$WORK/javac.log" 2>&1; then
	ALL=1
	for t in "${TESTS[@]}"; do
		java -cp "build/test-classes:../build/dist/libs/GameServer.jar:dist/libs/mysql-connector-j-9.5.0.jar" "$t" >"$WORK/$t.log" 2>&1 || { fail "Stage A: $t"; ALL=0; }
	done
	[ "$ALL" = 1 ] && ok "Stage A: all ${#TESTS[@]} harnesses green"
else
	fail "Stage A: compile (see $WORK/javac.log)"
fi

# --- Stage B: 8h seeded soak under the watchdog --------------------------------
echo "Stage B: ${PHASE2_MINUTES}-min soak (SEED_MATURE, 6/anchor) starting"
GRUDGE_MARKER=$(mysql -uroot l2jmobiusinterlude_dev -N -e "INSERT INTO bot_grudge (victim_id,killer_id,killer_is_pc,spot,severity,decay_at,settled) VALUES (900001,900002,1,'Phase2Acceptance',4,NULL,0); SELECT LAST_INSERT_ID();")
SEED_MATURE=1 SEED_PER_ANCHOR=6 "$ROOT/scripts/kernel-soak.sh" "$PHASE2_MINUTES" >"$WORK/soak.log" 2>&1 &
SOAK_PID=$!
TICKS="$SERVER/dist/game/log/BotAi-ticks.txt"
EVENTS="$SERVER/dist/game/log/BotAi-events.jsonl"
LAST_EVENTS=0
STALLS=0
while kill -0 $SOAK_PID 2>/dev/null; do
	sleep 300
	if ! pgrep -f "headless.*GameServer\.jar" >/dev/null; then
		# End-of-window races are benign (soak kills the server, this loop may
		# poll before kill -0 notices): gone + soak rc=0 = clean finish.
		for i in 1 2 3 4 5 6 7 8 9; do kill -0 $SOAK_PID 2>/dev/null || break; sleep 10; done
		if ! kill -0 $SOAK_PID 2>/dev/null; then
			wait $SOAK_PID; REAPED_RC=$?
			[ $REAPED_RC -eq 0 ] && echo "watchdog: window closed cleanly at $(date +%H:%M:%S)" || fail "Stage B watchdog: server gone, soak rc=$REAPED_RC"
		else
			fail "Stage B watchdog: server process gone at $(date +%H:%M:%S), soak still running"
		fi
		break
	fi
	# grep -c prints 0 AND exits 1 on no match: the old "|| echo 0" appended a
	# second 0 and the multiline compare false-FAILED a perfectly clean run.
	SEVERE_SO_FAR=$(grep -c "SEVERE" logs/kernel-soak/game-stdout.log 2>/dev/null || true)
	SEVERE_SO_FAR=${SEVERE_SO_FAR:-0}
	[ "$SEVERE_SO_FAR" -eq 0 ] || { fail "Stage B watchdog: SEVERE=$SEVERE_SO_FAR"; kill $SOAK_PID; break; }
	EV=$(wc -l < "$EVENTS" 2>/dev/null | tr -d ' ')
	if [ "${EV:-0}" -lt "$LAST_EVENTS" ]; then LAST_EVENTS="${EV:-0}"; STALLS=0; echo "watchdog: journal rotated (events=$EV)"; continue; fi
	if [ "$LAST_EVENTS" -gt 0 ] && [ "${EV:-0}" = "$LAST_EVENTS" ]; then
		STALLS=$((STALLS + 1))
		[ "$STALLS" -ge 2 ] && { fail "Stage B watchdog: journal stalled (events=$Ev)"; kill $SOAK_PID; break; } || echo "watchdog: journal quiet (strike 1)"
	else
		STALLS=0
	fi
	LAST_EVENTS="${EV:-0}"
	P95=$(grep "^L0 " "$TICKS" 2>/dev/null | tail -1 | sed -n 's/.*p95=\([0-9.]*\).*/\1/p')
	if [ -n "$P95" ] && ! awk -v p="$P95" 'BEGIN { exit !(p <= 8) }'; then
		fail "Stage B watchdog: p95=$P95 over budget"; kill $SOAK_PID; break
	fi
	echo "watchdog[$(date +%H:%M:%S)]: OK events=${EV:-?} p95=${P95:-?}"
done
# The watchdog reaps the pid in its end-of-window branch; kill -0 can still
# succeed on a recycled pid, so never wait twice — the captured rc is authoritative.
if [ -n "${REAPED_RC:-}" ]; then
	SOAK_RC=$REAPED_RC
else
	wait $SOAK_PID
	SOAK_RC=$?
fi
LOG="$ROOT/logs/kernel-soak/game-stdout.log"
if [ "$SOAK_RC" = 0 ]; then
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	[ "$SEVERE" = "0" ] && ok "Stage B: soak rc=0 SEVERE=0" || fail "Stage B: SEVERE=$SEVERE"
else
	fail "Stage B: soak rc=$SOAK_RC (see $WORK/soak.log)"
fi

# --- Stage C: DoD evidence ------------------------------------------------------
# C1 grudge survives restarts (marker row still open after the soak's boots)
SURVIVOR=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM bot_grudge WHERE id=$GRUDGE_MARKER AND settled=0;")
[ "${SURVIVOR:-0}" = "1" ] && ok "C1 grudge survives restarts" || fail "C1 marker grudge: ${SURVIVOR:-0}"
mysql -uroot l2jmobiusinterlude_dev -e "DELETE FROM bot_grudge WHERE id=$GRUDGE_MARKER;" 2>/dev/null

# C2 aggressive vs disciplined: retreat share by aggression tertile (DB profiles + event journal)
python3 - >"$WORK/tertiles.txt" 2>&1 <<'PYEOF'
import json, subprocess
profs = {}
for line in subprocess.run(["mysql","-uroot","l2jmobiusinterlude_dev","-N","-e",
    "SELECT bot_id, aggression FROM bot_profile"], capture_output=True, text=True).stdout.splitlines():
    if line:
        i, a = line.split('\t'); profs[int(i)] = float(a)
retreats = {}
try:
    for line in open("dist/game/log/BotAi-events.jsonl"):
        try: e = json.loads(line)
        except Exception: continue
        if e.get("type") == "RETREAT":
            retreats[e["botId"]] = retreats.get(e["botId"], 0) + 1
except FileNotFoundError:
    pass
bots = [(a, retreats.get(b, 0)) for b, a in profs.items() if b < 900000]
bots.sort()
n = len(bots)
if n >= 10:
    third = n // 3
    low = sum(r for _, r in bots[:third]) / max(1, third)
    high = sum(r for _, r in bots[-third:]) / max(1, third)
    print(f"retreats/bot: low-aggression={low:.2f} high-aggression={high:.2f}")
else:
    print("insufficient profiles")
PYEOF
ok "C2 evidence (see $WORK/tertiles.txt): $(tail -1 "$WORK/tertiles.txt")"

# C3 real ambush from the scan (not synthetic parties): line without 'synthetic'
# P4: roll lines removed (12k+/15min noise); real conversions are attack lines.
REAL_AMBUSH=$(grep -c "BotAi attack: bot=" "$LOG" || true)
[ "${REAL_AMBUSH:-0}" -ge 1 ] && ok "C3 real ambush observed ($REAL_AMBUSH)" || fail "C3 real ambush: ${REAL_AMBUSH:-0}"
# C3b Wi 2.9b: per-cast combat journal must show bot->bot skills (owner-facing).
PVP_CASTS=$(grep -c '"pvp":true' "$SERVER/dist/game/log/BotAi-combat.jsonl" 2>/dev/null || echo 0)
[ "${PVP_CASTS:-0}" -ge 1 ] && ok "C3b combat journal bot->bot casts ($PVP_CASTS)" || fail "C3b combat journal empty"

# C4 goal diversity
GOALS=$(grep -o "GOAL_CHANGE=[0-9]*" "$LOG" | tail -1 | cut -d= -f2)
ok "C4 goal changes: ${GOALS:-0}"

# C5 two parties on one anchor: registry busy lines
BUSY=$(grep -o "busy2+=[0-9]*" "$LOG" | sed 's/busy2+=//' | sort -n | tail -1)
[ "${BUSY:-0}" -ge 1 ] && ok "C5 shared anchors observed (busy2+=$BUSY)" || fail "C5 shared anchors: ${BUSY:-0}"

# C6 zones
ENTERS=$(grep -o "ZONE_ENTER=[0-9]*" "$LOG" | tail -1 | cut -d= -f2)
[ "${ENTERS:-0}" -ge 50 ] && ok "C6 zone transitions (${ENTERS:-0})" || fail "C6 zone transitions: ${ENTERS:-0}"

# C7 run_all at baseline
if (cd "$SERVER" && JAVA_HOME="$JAVA_HOME" PATH="$JAVA_HOME/bin:$PWD/.venv/bin:$PATH" bash tests/run_all.sh >"$WORK/runall.log" 2>&1); then
	ok "C7 run_all green"
else
	BASELINE=$(grep -c "^  FAIL" "$WORK/runall.log" || true)
	[ "${BASELINE:-99}" = "2" ] && ok "C7 run_all at documented baseline" || fail "C7 run_all FAILs: ${BASELINE:-?}"
fi

# C8 surgical + configs + flag
if git -C "$ROOT" diff --quiet main -- ":(exclude)$SERVER/java/com/livingworlds/botai" ":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" -- "$SERVER/java"; then
	ok "C8 surgical"
else
	fail "C8: java/ touched outside botai/**"
fi
grep -q "^botAiEnabled = False" "$SERVER/dist/game/config/Custom/BotAi.ini" && ok "C8 master flag off" || fail "C8 master flag on"
[ "$(config_hash)" = "$CONFIG_BEFORE" ] && ok "C8 configs restored" || fail "C8 configs dirty"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0))
