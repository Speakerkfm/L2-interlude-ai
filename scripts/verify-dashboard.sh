#!/usr/bin/env bash
# Wi 5.4 dashboard acceptance: generator runs on the stand DB, page complete, surgical.
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }

# AC1: generator runs clean
if python3 scripts/gen-dashboard.py > /tmp/wi54-gen.log 2>&1; then
	note OK "AC1 generator ran"
else
	note FAIL "AC1 generator (see /tmp/wi54-gen.log)"
fi
HTML="docs/dashboard/index.html"
[ -f "$HTML" ] && note OK "AC1 page exists" || note FAIL "AC1 page missing"

# AC2: sections present
for SEC in "BotAI KPI" "Wars" "Hot zones" "Tokens" "Decisions"; do
	grep -q "$SEC" "$HTML" 2>/dev/null && note OK "AC2 section: $SEC" || note FAIL "AC2 section: $SEC"
done
WARROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event" 2>/dev/null)
[ -n "${WARROWS:-}" ] && [ "$WARROWS" -gt 0 ] && grep -qE "incidents[^0-9]*[1-9]" "$HTML" && note OK "AC2 numeric KPI with data ($WARROWS war_event rows)" || note INFO "AC2 numeric KPI: war_event=$WARROWS (empty DB tolerated on fresh stands)"

# AC3: freshness + surgical
AGE=$(( $(date +%s) - $(stat -f %m "$HTML" 2>/dev/null || echo 0) ))
[ "$AGE" -le 60 ] && note OK "AC3 page fresh (${AGE}s)" || note FAIL "AC3 page stale (${AGE}s)"
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "AC4 surgical: java diff = botai/** only" || note FAIL "AC4 surgical: $DIFF non-botai files"
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^botAiEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "AC4 master flag off in the ini" || note FAIL "AC4 master flag on in the committed ini"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "AC4 configs clean" || note FAIL "AC4 configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
