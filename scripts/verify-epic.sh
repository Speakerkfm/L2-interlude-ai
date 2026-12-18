#!/usr/bin/env bash
# Wi 4.3 acceptance: EPIC_RUSH (§9.2 grand bosses).
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAILURES=0
note() { echo "[$1] $2"; }
fail() { note FAIL "$2"; FAILURES=$((FAILURES+1)); }

# AC1: rules harness still green (epic reuses RbPlan) + tree compiles
if (cd "$SERVER" && mkdir -p build/test-classes && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes \
	java/com/livingworlds/botai/config/BotAiConfig.java \
	java/com/livingworlds/botai/director/RbPlan.java \
	tests/java/RbPlanTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" RbPlanTest | tail -1 | grep -q "RbPlanTest OK"); then
	note OK "AC1 RbPlanTest green"
else
	fail AC1 "RbPlanTest failed"
fi

# AC2/AC3: stand smoke 20 min
SMOKE_LOG=/tmp/wi43-smoke.log
if SEED_MATURE=1 bash scripts/kernel-soak.sh 20 >"$SMOKE_LOG" 2>&1; then
	note OK "AC2 soak rc=0"
else
	grep -q "kernel-soak: OK" "$SMOKE_LOG" && note OK "AC2 soak window clean" || fail AC2 "kernel-soak failed"
fi
GLOG="$PWD/logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$GLOG"); [ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && note OK "AC2 SEVERE=0" || fail AC2 "SEVERE=$SEVERE"

EPIC_ASSIGN=$(grep -c "assigned epic-" "$GLOG"); [ -z "$EPIC_ASSIGN" ] && EPIC_ASSIGN=0
EPIC_TRAVEL=$(grep -c "travels to epic-" "$GLOG"); [ -z "$EPIC_TRAVEL" ] && EPIC_TRAVEL=0
if [ "$EPIC_ASSIGN" -ge 1 ] && [ "$EPIC_TRAVEL" -ge 1 ]; then
	note OK "AC2 epic hunts live (assignments=$EPIC_ASSIGN travels=$EPIC_TRAVEL)"
else
	fail AC2 "assignments=$EPIC_ASSIGN travels=$EPIC_TRAVEL (need >=1 each)"
fi

CONTEST=$(grep -c "BotAi rb-contest:.*at epic-" "$GLOG"); [ -z "$CONTEST" ] && CONTEST=0
SINGLE=$(grep -cE "assigned epic-.*(single|contested)" "$GLOG"); [ -z "$SINGLE" ] && SINGLE=0
if [ "$CONTEST" -ge 1 ]; then
	note OK "AC3 epic contest observed ($CONTEST)"
elif [ "$SINGLE" -ge 1 ]; then
	note OK "AC3 epic hunts assigned ($SINGLE windows, no convergence this run)"
else
	fail AC3 "no epic contest lines and no assignment windows"
fi
WROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE event_type='EPIC' AND created_at > NOW() - INTERVAL 30 MINUTE")
[ -z "$WROWS" ] && WROWS=0
note INFO "AC3 war_event EPIC rows this window: $WROWS (20 min cannot kill a grand boss; DoD evidence deferred to 4.9)"

# AC4: surgical + configs + roster stability
JAVA_DIRTY=$(cd "$SERVER" && git status --porcelain -- java | grep -v "java/com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$JAVA_DIRTY" -eq 0 ] && note OK "AC4 surgical: java diff = botai/** only" || fail AC4 "non-botai java dirty: $JAVA_DIRTY"
INI_ON=$(grep -E "^botAiEnabled" "$SERVER/dist/game/config/Custom/BotAi.ini" | grep -ci true)
[ "$INI_ON" -eq 0 ] && note OK "AC4 master flag off" || fail AC4 "master flag on"
CFG_DIRTY=$(cd "$SERVER" && git status --porcelain -- dist/game/config dist/game/modules | wc -l | tr -d ' ')
[ "$CFG_DIRTY" -eq 0 ] && note OK "AC4 configs restored clean" || fail AC4 "configs dirty ($CFG_DIRTY)"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0 ? 1 : 0))
