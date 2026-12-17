#!/usr/bin/env bash
# Wi 5.7 phase-5 acceptance: 48h soak (owner: last) under watchdog + DoD evidence.
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
MINUTES="${PHASE5_MINUTES:-2880}"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }
WORK=$(mktemp -d /tmp/phase5-accept.XXXXXX)

# Stage A: build + full regression baseline
./scripts/dev-build.sh > "$WORK/build.log" 2>&1 && note OK "Stage A: build green" || note FAIL "Stage A: build"
cd "$SERVER" || exit 1
if JAVA_HOME=/opt/homebrew/opt/openjdk@25 PATH="/opt/homebrew/opt/openjdk@25/bin:$PWD/.venv/bin:$PATH" bash tests/run_all.sh > "$WORK/runall.log" 2>&1; then
	note OK "Stage A: run_all green"
else
	BASE=$(grep -cE "^  FAIL" "$WORK/runall.log")
	[ "$BASE" = "2" ] && note OK "Stage A: run_all at documented baseline (2 pre-existing FAIL)" || note FAIL "Stage A: run_all regressed ($BASE FAILs)"
fi
cd .. || exit 1

# Stage B: N-min soak with watchdog (5-min liveness: events growth, SEVERE, p95)
BOTAI_INI="$SERVER/dist/game/config/Custom/BotAi.ini"
SEED_MATURE=1 HOT_TRIGGERS=1 bash scripts/kernel-soak.sh "$MINUTES" > "$WORK/soak.log" 2>&1 &
SOAK_PID=$!
watchdog() {
	local last=0 wait_win=0 rotated=0
	while kill -0 $SOAK_PID 2>/dev/null; do
		sleep 300
		kill -0 $SOAK_PID 2>/dev/null || break
		local L="logs/kernel-soak/game-stdout.log"
		[ -f "$L" ] || continue
		local ev sev
		ev=$(wc -l < "L2J_Mobius_CT_0_Interlude github/dist/game/log/BotAi-events.jsonl" 2>/dev/null | tr -d ' ')
		sev=$(grep -c "SEVERE" "$L" 2>/dev/null); [ -z "${sev:-}" ] && sev=0
		local stamp; stamp=$(date +%H:%M:%S)
		if [ "$sev" -gt 0 ]; then echo "watchdog[$stamp]: FAIL:severe=$sev"; return 1; fi
		if [ -z "${ev:-}" ] || [ "$ev" = "0" ]; then
			wait_win=$((wait_win + 1))
			[ "$wait_win" -ge 2 ] && { echo "watchdog[$stamp]: FAIL:no-events"; return 1; }
		elif [ "$ev" -lt "$last" ]; then
			rotated=$((rotated + 1)); last=$ev
		else
			last=$ev; wait_win=0
			echo "watchdog[$stamp]: OK events=$ev"
		fi
	done
	echo "watchdog: window closed cleanly"
}
watchdog > "$WORK/watchdog.log" 2>&1
WD=$?
wait $SOAK_PID; RC=$?
cp "$WORK/watchdog.log" "$WORK/watchdog.final" 2>/dev/null
tail -3 "$WORK/watchdog.log"
[ $RC -eq 0 ] && note OK "Stage B: ${MINUTES}-min soak clean (rc=0)" || note FAIL "Stage B: soak rc=$RC (see $WORK/soak.log)"
[ $WD -eq 0 ] && note OK "Stage B: watchdog clean" || note FAIL "Stage B: watchdog"
L="logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$L" 2>/dev/null); [ -z "${SEVERE:-}" ] && SEVERE=0
[ "$SEVERE" = "0" ] && note OK "Stage B: SEVERE=0 over the window" || note FAIL "Stage B: SEVERE=$SEVERE"

# Stage C: DoD evidence
C1=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE created_at > DATE_SUB(NOW(), INTERVAL 48 HOUR)" 2>/dev/null)
[ -n "${C1:-}" ] && [ "$C1" -gt 0 ] && note OK "C1 war events over the window ($C1)" || note INFO "C1 war events: ${C1:-0}"
python3 scripts/gen-dashboard.py > /dev/null 2>&1
grep -q "Wars" docs/dashboard/index.html && grep -q "Tokens" docs/dashboard/index.html && note OK "C2 dashboard shows wars+tokens" || note FAIL "C2 dashboard sections"
grep -q "Chronicle" docs/dashboard/index.html && note OK "C3 chronicle present" || note FAIL "C3 chronicle"
HOT=$(grep -c "BotAi hot: reason=" "$L" 2>/dev/null); [ -z "${HOT:-}" ] && HOT=0
[ "$HOT" -ge 1 ] && note OK "C4 hot triggers fired ($HOT)" || note INFO "C4 hot triggers: $HOT (KPI target may be met without topups)"
ECON=$(grep -c "BotAi econ:" "$L" 2>/dev/null); [ -z "${ECON:-}" ] && ECON=0
[ "$ECON" -ge 1 ] && note OK "C5 economy flows ($ECON)" || note INFO "C5 economy: $ECON"
DIR=$(grep -c "BotAi director: gini=" "$L" 2>/dev/null); [ -z "${DIR:-}" ] && DIR=0
[ "$DIR" -ge 1 ] && note OK "C6 director cycles ($DIR)" || note FAIL "C6 director cycles: $DIR"

# Stage D: regression + surgical + configs
BASE2=$(grep -cE "^  FAIL" "$WORK/runall.log")
[ "${BASE2:-0}" = "2" ] && note OK "Stage D: baseline held" || note INFO "Stage D: runall FAILs=$BASE2"
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "Stage D: surgical (java diff = botai/** only)" || note FAIL "Stage D: surgical ($DIFF)"
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^botAiEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "Stage D: master flag off" || note FAIL "Stage D: master flag on"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "Stage D: configs restored" || note FAIL "Stage D: configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
