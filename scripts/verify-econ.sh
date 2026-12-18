#!/usr/bin/env bash
# Wi 5.3 war-economy acceptance: units + stand smoke (econ lines, m0, surgical).
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }

# AC1: unit
rm -rf /tmp/wi53 && mkdir /tmp/wi53
if find "$SERVER/java/com/livingworlds/botai" -name "*.java" -print0 | xargs -0 /opt/homebrew/opt/openjdk@25/bin/javac -cp "$SERVER/dist/libs/*" -d /tmp/wi53 2>/tmp/wi53-javac.log; then
	note OK "AC1 botai compiles"
else
	note FAIL "AC1 compile (see /tmp/wi53-javac.log)"
fi
cd "$SERVER/tests" || exit 1
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "/tmp/wi53:../dist/libs/*" -d /tmp/wi53 java/EconomyFlowTest.java \
	&& /opt/homebrew/opt/openjdk@25/bin/java -cp "/tmp/wi53:../dist/libs/*" com.livingworlds.botai.economy.EconomyFlowTest | tail -1 | grep -q "ALL OK"; then
	note OK "AC2 EconomyFlowTest green"
else
	note FAIL "AC2 EconomyFlowTest"
fi
cd ../.. || exit 1

# AC3: stand smoke - kills carry deposits/compensations, jsonl gains m0
SMOKE_LOG=/tmp/wi53-smoke.log
if SEED_MATURE=1 bash scripts/kernel-soak.sh 12 > "$SMOKE_LOG" 2>&1; then
	note OK "AC3 smoke ran clean"
else
	note FAIL "AC3 smoke (see $SMOKE_LOG)"
fi
L="logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$L" 2>/dev/null); [ -z "${SEVERE:-}" ] && SEVERE=0
[ "$SEVERE" = "0" ] && note OK "AC3 SEVERE=0" || note FAIL "AC3 SEVERE=$SEVERE"
ECON=$(grep -c "BotAi econ:" "$L" 2>/dev/null); [ -z "${ECON:-}" ] && ECON=0
[ "$ECON" -ge 1 ] && note OK "AC3 econ lines ($ECON)" || note FAIL "AC3 econ lines: $ECON"
M0=$(grep -c '"m0":' "$SERVER/dist/game/log/BotAi-director.jsonl" 2>/dev/null); [ -z "${M0:-}" ] && M0=0
[ "$M0" -ge 1 ] && note OK "AC3 m0 in director jsonl ($M0)" || note FAIL "AC3 m0 rows: $M0"

# AC4: surgical + master flag + configs
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "AC4 surgical: java diff = botai/** only" || note FAIL "AC4 surgical: $DIFF non-botai files"
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^botAiEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "AC4 master flag off in the ini" || note FAIL "AC4 master flag on in the committed ini"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "AC4 configs restored clean" || note FAIL "AC4 configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
