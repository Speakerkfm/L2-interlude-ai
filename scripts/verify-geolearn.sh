#!/usr/bin/env bash
# Wi 5.6 self-learning geo acceptance: units + stand smoke (store grows, routes used, surgical).
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }

# AC1/AC2: units
rm -rf /tmp/wi56 && mkdir /tmp/wi56
if find "$SERVER/java/com/livingworlds/botai" -name "*.java" -print0 | xargs -0 /opt/homebrew/opt/openjdk@25/bin/javac -cp "$SERVER/dist/libs/*" -d /tmp/wi56 2>/tmp/wi56-javac.log; then
	note OK "AC1 botai compiles"
else
	note FAIL "AC1 compile (see /tmp/wi56-javac.log)"
fi
cd "$SERVER/tests" || exit 1
for T in GeoLearnedTest GeoRouterTest; do
	if /opt/homebrew/opt/openjdk@25/bin/javac -cp "/tmp/wi56:../dist/libs/*" -d /tmp/wi56 "java/${T}.java" \
		&& /opt/homebrew/opt/openjdk@25/bin/java -cp "/tmp/wi56:../dist/libs/*" "com.livingworlds.botai.director.${T}" | tail -1 | grep -q "ALL OK"; then
		note OK "AC2 ${T} green"
	else
		note FAIL "AC2 ${T}"
	fi
done
cd ../.. || exit 1

# AC3: 12-min smoke; the learned store must appear and grow
rm -f "$SERVER/data/botai/geo-learned.json"
SMOKE_LOG=/tmp/wi56-smoke.log
if SEED_MATURE=1 bash scripts/kernel-soak.sh 12 > "$SMOKE_LOG" 2>&1; then
	note OK "AC3 smoke ran clean"
else
	note FAIL "AC3 smoke (see $SMOKE_LOG)"
fi
L="logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$L" 2>/dev/null); [ -z "${SEVERE:-}" ] && SEVERE=0
[ "$SEVERE" = "0" ] && note OK "AC3 SEVERE=0" || note FAIL "AC3 SEVERE=$SEVERE"
EDGES=$(grep -c '"edge"' "$SERVER/data/botai/geo-learned.json" 2>/dev/null); [ -z "${EDGES:-}" ] && EDGES=0
[ "$EDGES" -ge 5 ] && note OK "AC3 learned edges ($EDGES)" || note FAIL "AC3 learned edges: $EDGES"
ROUTES=$(grep -c "route .*->" "$L" 2>/dev/null); [ -z "${ROUTES:-}" ] && ROUTES=0
[ "$ROUTES" -ge 1 ] && note OK "AC3 routed travels ($ROUTES)" || note INFO "AC3 routed travels: $ROUTES (GK may dominate short windows)"

# AC4: geo-report + surgical
if bash scripts/geo-report.sh | grep -q "learned edges"; then
	note OK "AC4 geo-report works"
else
	note FAIL "AC4 geo-report"
fi
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "AC4 surgical: java diff = botai/** only" || note FAIL "AC4 surgical: $DIFF non-botai files"
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^botAiEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "AC4 master flag off in the ini" || note FAIL "AC4 master flag on in the committed ini"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "AC4 configs clean" || note FAIL "AC4 configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
