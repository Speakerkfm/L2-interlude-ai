#!/usr/bin/env bash
# Wi 5.8 cold->hot triggers acceptance: units + stand smoke (positive + control).
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }

# AC1: unit
rm -rf /tmp/wi58 && mkdir /tmp/wi58
if find "$SERVER/java/com/livingworlds/botai" -name "*.java" -print0 | xargs -0 /opt/homebrew/opt/openjdk@25/bin/javac -cp "$SERVER/dist/libs/*" -d /tmp/wi58 2>/tmp/wi58-javac.log; then
	note OK "AC1 botai compiles"
else
	note FAIL "AC1 compile (see /tmp/wi58-javac.log)"
fi
cd "$SERVER/tests" || exit 1
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "/tmp/wi58:../dist/libs/*" -d /tmp/wi58 java/HotTriggersTest.java \
	&& /opt/homebrew/opt/openjdk@25/bin/java -cp "/tmp/wi58:../dist/libs/*" com.livingworlds.botai.director.HotTriggersTest | tail -1 | grep -q "ALL OK"; then
	note OK "AC2 HotTriggersTest green"
else
	note FAIL "AC2 HotTriggersTest"
fi
cd ../.. || exit 1

# AC3: positive smoke — KPI starvation wakes cold bots through the public API
SMOKE_LOG=/tmp/wi58-smoke.log
if HOT_TRIGGERS=1 SEED_MATURE=1 bash scripts/kernel-soak.sh 10 > "$SMOKE_LOG" 2>&1; then
	note OK "AC3 positive smoke ran clean"
else
	note FAIL "AC3 positive smoke (see $SMOKE_LOG)"
fi
L="logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$L" 2>/dev/null); [ -z "${SEVERE:-}" ] && SEVERE=0
[ "$SEVERE" = "0" ] && note OK "AC3 SEVERE=0" || note FAIL "AC3 SEVERE=$SEVERE"
HOT=$(grep -c "BotAi hot: reason=" "$L" 2>/dev/null); [ -z "${HOT:-}" ] && HOT=0
[ "$HOT" -ge 1 ] && note OK "AC3 hot wake-ups ($HOT)" || note FAIL "AC3 hot wake-ups: $HOT"

# AC4: control — triggers off in the committed ini; configs clean
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^hotTriggersEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "AC4 hotTriggers off in the committed ini" || note FAIL "AC4 hotTriggers on in the committed ini"
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "AC4 surgical: java diff = botai/** only" || note FAIL "AC4 surgical: $DIFF non-botai files"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "AC4 configs clean" || note FAIL "AC4 configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
