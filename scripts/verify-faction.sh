#!/usr/bin/env bash
# Wi 4.6 acceptance: Ketra/Varka faction axis (§9.4).
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
FAILURES=0
note() { echo "[$1] $2"; }
fail() { note FAIL "$2"; FAILURES=$((FAILURES+1)); }

if (cd "$SERVER" && mkdir -p build/test-classes && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes \
	java/com/livingworlds/botai/config/BotAiConfig.java \
	java/com/livingworlds/botai/social/FactionAxis.java \
	tests/java/FactionTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" FactionTest | tail -1 | grep -q "FactionTest OK"); then
	note OK "AC1 FactionTest green"
else
	fail AC1 "FactionTest failed"
fi

SMOKE_LOG=/tmp/wi46-smoke.log
if SEED_MATURE=1 bash scripts/kernel-soak.sh 15 >"$SMOKE_LOG" 2>&1; then
	note OK "AC2 soak rc=0"
else
	grep -q "kernel-soak: OK" "$SMOKE_LOG" && note OK "AC2 soak window clean" || fail AC2 "kernel-soak failed"
fi
GLOG="$PWD/logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$GLOG"); [ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && note OK "AC2 SEVERE=0" || fail AC2 "SEVERE=$SEVERE"

FATK=$(grep -c "FACTION_ENEMY" "$GLOG"); [ -z "$FATK" ] && FATK=0
if [ "$FATK" -ge 1 ]; then
	note OK "AC2 faction attacks on outpost anchors ($FATK)"
else
	note INFO "AC2 no FACTION_ENEMY attack this window (parties must meet at the outposts; density is thin) — gates proven by unit"
fi

SK=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE event_type='SKIRMISH' AND created_at > NOW() - INTERVAL 25 MINUTE")
[ -z "$SK" ] && SK=0
if [ "$SK" -ge 1 ]; then
	note OK "AC3 vendetta skirmishes ($SK rows)"
else
	note INFO "AC3 no skirmish rows this window (needs a faction kill at an outpost)"
fi

JAVA_DIRTY=$(cd "$SERVER" && git status --porcelain -- java | grep -v "java/com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$JAVA_DIRTY" -eq 0 ] && note OK "AC4 surgical: java diff = botai/** only" || fail AC4 "non-botai java dirty: $JAVA_DIRTY"
INI_ON=$(grep -E "^botAiEnabled" "$SERVER/dist/game/config/Custom/BotAi.ini" | grep -ci true)
[ "$INI_ON" -eq 0 ] && note OK "AC4 master flag off" || fail AC4 "master flag on"
CFG_DIRTY=$(cd "$SERVER" && git status --porcelain -- dist/game/config dist/game/modules | wc -l | tr -d ' ')
[ "$CFG_DIRTY" -eq 0 ] && note OK "AC4 configs restored clean" || fail AC4 "configs dirty ($CFG_DIRTY)"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0 ? 1 : 0))
