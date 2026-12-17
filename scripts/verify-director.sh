#!/usr/bin/env bash
# Wi 5.1 WorldDirector acceptance: units + stand smoke (status lines, jsonl, surgical).
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }

# AC1/AC2: units
rm -rf /tmp/wi51 && mkdir /tmp/wi51
if find "$SERVER/java/com/livingworlds/botai" -name "*.java" -print0 | xargs -0 /opt/homebrew/opt/openjdk@25/bin/javac -cp "$SERVER/dist/libs/*" -d /tmp/wi51 2>/tmp/wi51-javac.log; then
	note OK "AC1 botai compiles"
else
	note FAIL "AC1 compile (see /tmp/wi51-javac.log)"
fi
cd "$SERVER/tests" || exit 1
UNIT_RC=0
for T in WorldMetricsTest WorldDirectorTest; do
	if /opt/homebrew/opt/openjdk@25/bin/javac -cp "/tmp/wi51:../dist/libs/*" -d /tmp/wi51 "java/${T}.java" \
		&& /opt/homebrew/opt/openjdk@25/bin/java -cp "/tmp/wi51:../dist/libs/*" "com.livingworlds.botai.director.${T}" | tail -1 | grep -q "ALL OK"; then
		note OK "AC2 ${T} green"
	else
		note FAIL "AC2 ${T}"
		UNIT_RC=1
	fi
done
cd ../.. || exit 1

# AC3: stand smoke - director cycle forced to 5 min, 20 min window
SMOKE_LOG=/tmp/wi51-smoke.log
if SEED_MATURE=1 DIRECTOR_STAND=1 bash scripts/kernel-soak.sh 20 > "$SMOKE_LOG" 2>&1; then
	note OK "AC3 smoke ran clean"
else
	note FAIL "AC3 smoke (see $SMOKE_LOG)"
fi
L="logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$L" 2>/dev/null); [ -z "${SEVERE:-}" ] && SEVERE=0
[ "$SEVERE" = "0" ] && note OK "AC3 SEVERE=0" || note FAIL "AC3 SEVERE=$SEVERE"
LINES=$(grep -c "BotAi director: gini=" "$L" 2>/dev/null); [ -z "${LINES:-}" ] && LINES=0
[ "$LINES" -ge 1 ] && note OK "AC3 director status lines ($LINES)" || note FAIL "AC3 director status lines: $LINES"
JSONL="$SERVER/dist/game/log/BotAi-director.jsonl"
JSONN=$(wc -l < "$JSONL" 2>/dev/null | tr -d ' '); [ -z "${JSONN:-}" ] && JSONN=0
[ "$JSONN" -ge 1 ] && note OK "AC3 director jsonl ($JSONN rows)" || note FAIL "AC3 director jsonl: $JSONN"

# AC4: surgical + master flag + configs
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "AC4 surgical: java diff = botai/** only" || note FAIL "AC4 surgical: $DIFF non-botai files"
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^botAiEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "AC4 master flag off in the ini" || note FAIL "AC4 master flag on in the committed ini"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "AC4 configs restored clean" || note FAIL "AC4 configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
