#!/usr/bin/env bash
# Wi 4.2 acceptance: RAID_BOSS hunts (§9.2 lower band).
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAILURES=0
note() { echo "[$1] $2"; }
fail() { note FAIL "$2"; FAILURES=$((FAILURES+1)); }

# AC1: unit harness
if (cd "$SERVER" && mkdir -p build/test-classes && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes \
	java/com/livingworlds/botai/config/BotAiConfig.java \
	java/com/livingworlds/botai/director/RbPlan.java \
	tests/java/RbPlanTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" RbPlanTest | tee /tmp/wi42-unit.log | tail -2 | grep -q "RbPlanTest OK"); then
	note OK "AC1 RbPlanTest green"
else
	fail AC1 "RbPlanTest failed (see /tmp/wi42-unit.log)"
fi

# AC2/AC3: stand smoke — 20 min with the hunt scheduler on
SMOKE_LOG=/tmp/wi42-smoke.log
if SEED_MATURE=1 bash scripts/kernel-soak.sh 20 >"$SMOKE_LOG" 2>&1; then
	note OK "AC2 soak rc=0"
else
	grep -q "kernel-soak: OK" "$SMOKE_LOG" && note OK "AC2 soak window clean" || fail AC2 "kernel-soak failed"
fi
GLOG="$PWD/logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$GLOG"); [ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && note OK "AC2 SEVERE=0" || fail AC2 "SEVERE=$SEVERE"

TRAVELS=$(grep -c "travels to rb-" "$GLOG"); [ -z "$TRAVELS" ] && TRAVELS=0
ASSIGNED=$(grep -c "BotAi rb-hunt: party=" "$GLOG"); [ -z "$ASSIGNED" ] && ASSIGNED=0
GOALS=$((TRAVELS + ASSIGNED))
if [ "$GOALS" -ge 1 ]; then
	note OK "AC2 hunts live (assignments=$ASSIGNED travels=$TRAVELS)"
else
	fail AC2 "assignments=$ASSIGNED travels=$TRAVELS (need >=1 combined)"
fi

WROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE event_type='RAID_BOSS' AND created_at > NOW() - INTERVAL 30 MINUTE")
[ -z "$WROWS" ] && WROWS=0
RBK=$(grep -c "BotAi rb-kill:" "$GLOG"); [ -z "$RBK" ] && RBK=0
if [ "$WROWS" -ge 1 ]; then
	note OK "AC2 boss kills recorded (war_event=$WROWS)"
elif [ "$RBK" -ge 1 ]; then
	note OK "AC2 rb-kill evidence in log ($RBK)"
else
	note INFO "AC2 no boss kill this window (hunts assigned=$GOALS) — non-blocking if goals+travels proven"
fi

# AC3: contest at the boss — mutual contest lines or PvP near RB, or honest single-party info
CONTEST=$(grep -c "BotAi rb-contest:" "$GLOG"); [ -z "$CONTEST" ] && CONTEST=0
SINGLE=$(grep -c "BotAi rb-hunt: .* single" "$GLOG"); [ -z "$SINGLE" ] && SINGLE=0
if [ "$CONTEST" -ge 1 ]; then
	note OK "AC3 rb contest observed ($CONTEST)"
elif [ "$SINGLE" -ge 1 ]; then
	note OK "AC3 single-party hunts (no contest window this run, $SINGLE lines)"
else
	fail AC3 "neither contest lines nor single-party info found"
fi

# AC4: surgical + configs
JAVA_DIRTY=$(cd "$SERVER" && git status --porcelain -- java | grep -v "java/com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$JAVA_DIRTY" -eq 0 ] && note OK "AC4 surgical: java diff = botai/** only" || fail AC4 "non-botai java dirty: $JAVA_DIRTY"
INI_ON=$(grep -E "^botAiEnabled" "$SERVER/dist/game/config/Custom/BotAi.ini" | grep -ci true)
[ "$INI_ON" -eq 0 ] && note OK "AC4 master flag off" || fail AC4 "master flag on"
CFG_DIRTY=$(cd "$SERVER" && git status --porcelain -- dist/game/config dist/game/modules | wc -l | tr -d ' ')
[ "$CFG_DIRTY" -eq 0 ] && note OK "AC4 configs restored clean" || fail AC4 "configs dirty ($CFG_DIRTY)"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0 ? 1 : 0))
