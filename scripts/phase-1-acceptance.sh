#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-1.8] phase-acceptance (spec docs/specs/phase-1/phase-acceptance.md).
#
# Stage A: unit stages of all Wi verifiers (1.1-1.7 harnesses compile+run).
# Stage B: watchdog soak — ASSIST=1 kernel-soak for PHASE1_MINUTES with a
#          fail-fast watchdog every 5 min: process alive, SEVERE/FATAL=0,
#          L0 ticks advancing, p95<=8/p50<=3, focus share >=0.8, event journal
#          growing. Any violation kills the run and FAILs with the metric name.
# Stage C: geo re-probe in REAL hot mode (living-measure), 0 stuck expected.
# Stage D: full run_all regression.
#
# Owner decisions 2026-12-15: soak duration 1 h (deviation from TDD §14.3's
# 4 h — documented); 10-min watchdog probe run first (same script, minutes=10).
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WORK="$(mktemp -d /tmp/phase1-accept.XXXXXX)"
trap 'rm -rf "$WORK"' EXIT
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"

# The stand is single-slot: one game port, one dev schema. Overlapping runs
# kill each other's servers (incident: the 1h acceptance's geo cleanup shot
# the 4h soak's server mid-run). Lock it for the whole acceptance.
exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then
	echo "[FAIL] another stand run holds /tmp/l2-stand.lock"
	exit 1
fi

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
PHASE1_MINUTES="${PHASE1_MINUTES:-60}"
GEO_MINUTES="${GEO_MINUTES:-45}"
RUN_GEO="${RUN_GEO:-1}"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

# --- Stage A: all Wi harnesses (quick stages, no repeats of their smokes) ----
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
SOURCES=("$SERVER"/java/com/livingworlds/botai/config/BotAiConfig.java "$SERVER"/java/com/livingworlds/botai/layers/*.java "$SERVER"/java/com/livingworlds/botai/events/*.java "$SERVER"/java/com/livingworlds/botai/persistence/*.java "$SERVER"/java/com/livingworlds/botai/mind/*.java "$SERVER"/java/com/livingworlds/botai/kernel/BehaviorKernel.java "$SERVER"/java/com/livingworlds/botai/kernel/BotHandle.java "$SERVER"/java/com/livingworlds/botai/kernel/TickContext.java "$SERVER"/java/com/livingworlds/botai/kernel/TickRoster.java "$SERVER"/java/com/livingworlds/botai/observe/TickMonitor.java)
TESTS=(PersistenceDaoTest TraitTuningTest HostilityClassifierTest GrudgeFlowTest KarmaPolicyTest GrudgePkWeightTest AmbushRollTest GoapLiteTest SpotPickerTest PresenceRegistryTest BehaviorKernelTest TickMonitorTest CombatFsmTest PotionThresholdsTest L1ScoringTest FocusBusTest DisciplineTest RetreatSignalTest OverkillTest SafePointTest PursuitTest EventBusTest SpotContestTest RbPlanTest FactionTest BotAiConfigTest)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${SOURCES[@]}" "$SERVER"/tests/java/*.java >"$WORK"/p18-javac.log 2>&1; then
	ALL_PASS=1
	for t in "${TESTS[@]}"; do
		if ! (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" "$t" >"$WORK"/p18-$t.log 2>&1); then
			ALL_PASS=0
			fail "Stage A: $t"
		fi
	done
	[ "$ALL_PASS" = 1 ] && ok "Stage A: all ${#TESTS[@]} harnesses green"
else
	fail "Stage A: compile failed (see "$WORK"/p18-javac.log)"
fi

# --- Stage B: watchdog soak ----------------------------------------------------
SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
TICKS="$SERVER/dist/game/log/BotAi-ticks.txt"
EVENTS="$SERVER/dist/game/log/BotAi-events.jsonl"
rm -f "$EVENTS" "$SERVER/dist/game/log/BotAi-ticks.txt"
LAST_COUNT=0
LAST_EVENTS=0
STALL_STRIKES=0
WATCHDOG_STATUS="starting"

watchdog_report() { echo "watchdog[$(date +%H:%M:%S)]: $1"; }

watchdog_check() {
	# Liveness only matters DURING the soak; the final verdict after a clean
	# exit reads artifacts, so allow the caller to skip the process check.
	if [ "${1:-live}" = "live" ] && ! pgrep -f "headless.*Server\.jar" >/dev/null; then
		WATCHDOG_STATUS="FAIL:server-dead"
		return 1
	fi
	local severe fatal
	severe=$(grep -c "SEVERE" "$SOAK_LOG" 2>/dev/null || true)
	fatal=$(grep -c "FATAL" "$SOAK_LOG" 2>/dev/null || true)
	if [ "${severe:-0}" != "0" ] || [ "${fatal:-0}" != "0" ]; then
		WATCHDOG_STATUS="FAIL:severe=$severe fatal=$fatal"
		return 1
	fi
	local line p50 p95 count
	line=$(grep "^L0 " "$TICKS" 2>/dev/null | tail -1)
	count=$(echo "$line" | sed -n 's/L0 count=\([0-9]*\).*/\1/p')
	p50=$(echo "$line" | sed -n 's/.*p50=\([0-9.]*\).*/\1/p')
	p95=$(echo "$line" | sed -n 's/.*p95=\([0-9.]*\).*/\1/p')
	if [ -z "$count" ]; then
		# Live windows tolerate this (materialization takes minutes); the
		# FINAL artifact check does not: a soak with zero ticks is a failure
		# no matter how clean the logs look.
		WATCHDOG_STATUS="FAIL:no-ticks-entire-run"
		[ "${1:-live}" = "live" ] && WATCHDOG_STATUS="WAIT:no-ticks-yet"
		return 0
	fi
	# NOTE: the monitor's count is RING OCCUPANCY (fixed 1024 capacity), not a
	# cumulative counter — it cannot signal liveness. Liveness = the event
	# journal growing (ASSIST mode produces hundreds of events per minute).
	LAST_COUNT=$count
	if awk -v p="$p95" 'BEGIN { exit !(p <= 8) }' && awk -v p="$p50" 'BEGIN { exit !(p <= 3) }'; then
		:
	else
		WATCHDOG_STATUS="FAIL:p95=$p95 p50=$p50 (budget 8/3)"
		return 1
	fi
	local ev
	ev=$(wc -l < "$EVENTS" 2>/dev/null | tr -d ' ')
	if [ "${ev:-0}" -lt "$LAST_EVENTS" ]; then
		# The journal rotates at eventLogMaxBytes: a smaller count means a new
		# file, not data loss (incident: rotation read as "journal-shrank").
		LAST_EVENTS=${ev:-0}
		STALL_STRIKES=0
		WATCHDOG_STATUS="OK:journal-rotated(events=$ev)"
		return 0
	fi
	if [ "${1:-live}" = "live" ] && [ "$LAST_EVENTS" -gt 0 ] && [ "${ev:-0}" -eq "$LAST_EVENTS" ]; then
		STALL_STRIKES=$((STALL_STRIKES + 1))
		if [ "$STALL_STRIKES" -ge 2 ]; then
			WATCHDOG_STATUS="FAIL:journal-stalled(events=$ev,2windows)"
			return 1
		fi
		WATCHDOG_STATUS="WAIT:journal-quiet(events=$ev)"
		return 0
	fi
	STALL_STRIKES=0
	LAST_EVENTS=${ev:-0}
	local share
	share=$(grep "BotAi assist: share=" "$SOAK_LOG" 2>/dev/null | tail -1 | sed -n 's/.*share=\([0-9.]*\)\/.*/\1/p')
	if [ -n "$share" ] && ! awk -v s="$share" 'BEGIN { exit !(s >= 0.8) }'; then
		WATCHDOG_STATUS="FAIL:focus-share=$share"
		return 1
	fi
	WATCHDOG_STATUS="OK:p95=$p95 p50=$p50 count=$count events=$LAST_EVENTS share=${share:-n/a}"
	return 0
}

echo "Stage B: ${PHASE1_MINUTES}-min watchdog soak starting"
ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$PHASE1_MINUTES" >"$WORK"/p18-soak.log 2>&1 &
SOAK_PID=$!
sleep 90 # boot window: no ticks expected yet
while kill -0 "$SOAK_PID" 2>/dev/null; do
	if ! watchdog_check; then
		watchdog_report "$WATCHDOG_STATUS"
		pkill -f "headless.*Server\.jar" 2>/dev/null
		kill "$SOAK_PID" 2>/dev/null
		fail "Stage B soak aborted: $WATCHDOG_STATUS"
		break
	fi
	watchdog_report "$WATCHDOG_STATUS"
	sleep 300
done
wait "$SOAK_PID" 2>/dev/null
SOAK_RC=$?
if [ "$FAILURES" = 0 ]; then
	if [ "$SOAK_RC" = 0 ] && watchdog_check artifacts >/dev/null 2>&1; then
		ok "Stage B: ${PHASE1_MINUTES}-min soak clean, artifacts verified ($WATCHDOG_STATUS)"
	else
		fail "Stage B: soak rc=$SOAK_RC artifacts=$WATCHDOG_STATUS"
	fi
fi

# --- Stage C: geo re-probe in hot mode ------------------------------------------
if [ "$RUN_GEO" = "1" ]; then
	if "$ROOT/scripts/geo-probe.sh" "$GEO_MINUTES" >"$WORK"/p18-geo.log 2>&1; then
		STUCK=$(python3 -c "import json;d=json.load(open('$ROOT/data/botai/geo-vetting.json'));print(len(d.get('blacklist',d.get('stuck',[]))))" 2>/dev/null || echo "parse-error")
		if [ "$STUCK" = "0" ]; then
			ok "Stage C: geo hot re-probe ${GEO_MINUTES} min, 0 stuck"
		else
			fail "Stage C: stuck=$STUCK (see data/botai/geo-vetting.json)"
		fi
	else
		fail "Stage C: geo-probe failed (see "$WORK"/p18-geo.log)"
	fi
else
	echo "Stage C skipped (RUN_GEO=0)"
fi

# --- Stage D: full regression ----------------------------------------------------
if (cd "$SERVER" && JAVA_HOME="$JAVA_HOME" PATH="$JAVA_HOME/bin:$PWD/.venv/bin:$PATH" bash tests/run_all.sh >"$WORK"/p18-runall.log 2>&1); then
	ok "Stage D: run_all fully green"
else
	BASELINE=$(grep -c "^  FAIL" "$WORK"/p18-runall.log || true)
	if [ "$BASELINE" = "2" ]; then
		ok "Stage D: run_all at documented baseline (2 pre-existing FAIL)"
	else
		fail "Stage D: run_all FAIL count=$BASELINE (baseline is 2)"
	fi
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
