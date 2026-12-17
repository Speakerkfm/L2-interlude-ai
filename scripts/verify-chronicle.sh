#!/usr/bin/env bash
# Wi 5.5 chronicle acceptance: live feed on the dashboard, watch mode, surgical.
set -u
cd "$(dirname "$0")/.." || exit 1
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAIL=0
note() { echo "[${1}] ${2}"; [ "$1" = FAIL ] && FAIL=$((FAIL+1)); return 0; }

# AC2: static chronicle section on a fresh page
python3 scripts/gen-dashboard.py > /tmp/wi55-gen.log 2>&1 || note FAIL "AC2 generator"
HTML="docs/dashboard/index.html"
grep -q "Chronicle" "$HTML" 2>/dev/null && note OK "AC2 chronicle section" || note FAIL "AC2 chronicle section"
grep -q "data-filter" "$HTML" 2>/dev/null && note OK "AC2 filter classes" || note FAIL "AC2 filter classes"
EV="$SERVER/dist/game/log/BotAi-events.jsonl"
EVN=$(wc -l < "$EV" 2>/dev/null | tr -d ' '); [ -z "${EVN:-}" ] && EVN=0
if [ "$EVN" -gt 0 ]; then
	grep -qE "chronicle-line" "$HTML" && note OK "AC2 feed rows (jsonl=$EVN)" || note FAIL "AC2 feed rows"
else
	note INFO "AC2 feed rows: empty events.jsonl tolerated"
fi

# AC1/AC3: watch mode refreshes <=2s; injected event appears <=1s
if timeout 7 python3 scripts/gen-dashboard.py --watch > /tmp/wi55-watch.log 2>&1; then
	note FAIL "AC1 watch exited early (see /tmp/wi55-watch.log)"
else
	M1=$(stat -f %m "$HTML" 2>/dev/null || echo 0); sleep 2; M2=$(stat -f %m "$HTML" 2>/dev/null || echo 0)
	[ "$M2" -gt "$M1" ] && note OK "AC1 watch refreshes (mtime +$((M2-M1))s)" || note FAIL "AC1 watch stale"
fi
TS=$(python3 -c "import time;print(int(time.time()*1000))")
echo "{\"ts\":$TS,\"type\":\"AMBUSH_STARTED\",\"botId\":990001,\"targetId\":990002}" >> "$EV" || true
sleep 1.5
python3 scripts/gen-dashboard.py > /dev/null 2>&1
grep -q "990001" "$HTML" && note OK "AC3 injected event rendered" || note FAIL "AC3 injected event missing"
python3 - <<'EOF' || true
import subprocess
EV = "L2J_Mobius_CT_0_Interlude github/dist/game/log/BotAi-events.jsonl"
lines = open(EV, errors="ignore").read().splitlines()
kept = [l for l in lines if "990001" not in l]
open(EV, "w").write("\n".join(kept) + ("\n" if kept else ""))
print("cleaned test line")
EOF

# AC4: surgical
DIFF=$(cd "$SERVER" && git diff HEAD --name-only -- java | grep -v "com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && note OK "AC4 surgical: java diff = botai/** only" || note FAIL "AC4 surgical: $DIFF non-botai files"
GS=$(git show HEAD:"L2J_Mobius_CT_0_Interlude github/dist/game/config/Custom/BotAi.ini" | grep -E "^botAiEnabled" | grep -c "False")
[ "$GS" = "1" ] && note OK "AC4 master flag off in the ini" || note FAIL "AC4 master flag on in the committed ini"
DIRTY=$(git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && note OK "AC4 configs clean" || note FAIL "AC4 configs dirty ($DIRTY)"

echo "== result: $FAIL failure(s) =="
exit $FAIL
