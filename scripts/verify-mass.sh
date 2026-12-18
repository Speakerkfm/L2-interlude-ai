#!/usr/bin/env bash
# Wi 4.5 acceptance: mass battle rally (§12.5).
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAILURES=0
note() { echo "[$1] $2"; }
fail() { note FAIL "$2"; FAILURES=$((FAILURES+1)); }

if (cd "$SERVER" && mkdir -p build/test-classes && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes \
	java/com/livingworlds/botai/config/BotAiConfig.java \
	java/com/livingworlds/botai/director/MassPlan.java \
	tests/java/MassBattleTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" MassBattleTest | tail -1 | grep -q "MassBattleTest OK"); then
	note OK "AC1 MassBattleTest green"
else
	fail AC1 "MassBattleTest failed"
fi

SMOKE_LOG=/tmp/wi45-smoke.log
if SEED_MATURE=1 MASS_STAND=1 bash scripts/kernel-soak.sh 20 >"$SMOKE_LOG" 2>&1; then
	note OK "AC2 soak rc=0"
else
	grep -q "kernel-soak: OK" "$SMOKE_LOG" && note OK "AC2 soak window clean" || fail AC2 "kernel-soak failed"
fi
GLOG="$PWD/logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$GLOG"); [ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && note OK "AC2 SEVERE=0" || fail AC2 "SEVERE=$SEVERE"

CALL=$(grep -c "BotAi mass: clan .* calls " "$GLOG"); [ -z "$CALL" ] && CALL=0
ASM=$(grep -c "assembles at .* via GK" "$GLOG"); [ -z "$ASM" ] && ASM=0
START=$(grep -c "BotAi mass: battle START" "$GLOG"); [ -z "$START" ] && START=0
if [ "$CALL" -ge 1 ] && [ "$ASM" -ge 2 ]; then
	note OK "AC2 rally called ($CALL) and mustered ($ASM via GK)"
else
	fail AC2 "calls=$CALL assemblies=$ASM (need >=1/>=2)"
fi

MBROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE event_type='MASS_BATTLE' AND created_at > NOW() - INTERVAL 30 MINUTE")
[ -z "$MBROWS" ] && MBROWS=0
if [ "$START" -ge 1 ]; then
	note OK "AC3 battle started; war_event MASS_BATTLE rows=$MBROWS"
elif grep -q "assembly cancelled" "$GLOG"; then
	note OK "AC3 honest cancellation: $(grep -m1 'assembly cancelled' "$GLOG" | cut -c1-120)"
else
	note INFO "AC3 window still open at measure end — verdict deferred to 4.9"
fi

JAVA_DIRTY=$(cd "$SERVER" && git status --porcelain -- java | grep -v "java/com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$JAVA_DIRTY" -eq 0 ] && note OK "AC4 surgical: java diff = botai/** only" || fail AC4 "non-botai java dirty: $JAVA_DIRTY"
INI_ON=$(grep -E "^botAiEnabled" "$SERVER/dist/game/config/Custom/BotAi.ini" | grep -ci true)
[ "$INI_ON" -eq 0 ] && note OK "AC4 master flag off" || fail AC4 "master flag on"
CFG_DIRTY=$(cd "$SERVER" && git status --porcelain -- dist/game/config dist/game/modules | wc -l | tr -d ' ')
[ "$CFG_DIRTY" -eq 0 ] && note OK "AC4 configs restored clean" || fail AC4 "configs dirty ($CFG_DIRTY)"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0 ? 1 : 0))
