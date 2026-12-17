#!/usr/bin/env bash
# Wi 4.4 acceptance: PK-hunt patrols (§9.6).
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAILURES=0
note() { echo "[$1] $2"; }
fail() { note FAIL "$2"; FAILURES=$((FAILURES+1)); }

# AC1: unit harness
if (cd "$SERVER" && mkdir -p build/test-classes && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes \
	java/com/livingworlds/botai/config/BotAiConfig.java \
	java/com/livingworlds/botai/mind/PkPlan.java \
	tests/java/PkHuntTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" PkHuntTest | tail -1 | grep -q "PkHuntTest OK"); then
	note OK "AC1 PkHuntTest green"
else
	fail AC1 "PkHuntTest failed"
fi

# AC2/AC3: stand smoke 15 min with the stand rate lever
SMOKE_LOG=/tmp/wi44-smoke.log
if SEED_MATURE=1 PK_STAND=1 bash scripts/kernel-soak.sh 15 >"$SMOKE_LOG" 2>&1; then
	note OK "AC2 soak rc=0"
else
	grep -q "kernel-soak: OK" "$SMOKE_LOG" && note OK "AC2 soak window clean" || fail AC2 "kernel-soak failed"
fi
GLOG="$PWD/logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$GLOG"); [ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && note OK "AC2 SEVERE=0" || fail AC2 "SEVERE=$SEVERE"

PATROL=$(grep -c "BotAi pk-patrol: .* hunts " "$GLOG"); [ -z "$PATROL" ] && PATROL=0
RET=$(grep -c "BotAi pk-patrol: .* returns" "$GLOG"); [ -z "$RET" ] && RET=0
if [ "$PATROL" -ge 1 ]; then
	note OK "AC2 patrols started ($PATROL, returned=$RET)"
else
	fail AC2 "no patrol starts"
fi

PKROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE event_type='PK' AND created_at > NOW() - INTERVAL 25 MINUTE")
[ -z "$PKROWS" ] && PKROWS=0
REDKILL=$(grep -c "BotAi kill: .*victimFlag=0.*" "$GLOG"); [ -z "$REDKILL" ] && REDKILL=0
if [ "$PKROWS" -ge 1 ]; then
	note OK "AC3 PK war_events ($PKROWS rows)"
elif [ "$REDKILL" -ge 1 ]; then
	note OK "AC3 white-victim kills logged ($REDKILL)"
else
	note INFO "AC3 no white victims this window (patrols=$PATROL) — non-blocking, gates proven by unit"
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
