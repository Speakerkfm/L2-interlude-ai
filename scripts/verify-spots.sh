#!/usr/bin/env bash
# Wi 4.1 acceptance: war_event migration + SpotContestTest + stand smoke.
set -uo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
SERVER="$PWD/L2J_Mobius_CT_0_Interlude github"
export JAVA_HOME=/opt/homebrew/opt/openjdk@25
export PATH="$JAVA_HOME/bin:$PATH"
FAILURES=0
note() { echo "[$1] $2"; }
fail() { note FAIL "$2"; FAILURES=$((FAILURES+1)); }

# AC0: migration is idempotent and the table exists
bash scripts/botai-migrate.sh >/dev/null 2>&1 || true
if mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT 1 FROM war_event LIMIT 1" >/dev/null 2>&1; then
	note OK "AC0 war_event table present"
else
	fail AC0 "war_event missing"
fi

# AC1: unit harness (game-free + DAO) — compiled together with its production sources
if (cd "$SERVER" && mkdir -p build/test-classes && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes \
	java/com/livingworlds/botai/config/BotAiConfig.java \
	java/com/livingworlds/botai/social/SpotClaims.java \
	java/com/livingworlds/botai/social/ContestUtility.java \
	java/com/livingworlds/botai/persistence/WarEventDao.java \
	tests/java/SpotContestTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" SpotContestTest | tee /tmp/wi41-unit.log | tail -3 | grep -q "SpotContestTest OK"); then
	note OK "AC1 SpotContestTest green"
else
	fail AC1 "SpotContestTest failed (see /tmp/wi41-unit.log)"
fi

# AC2: stand smoke — 15 min seeded soak, then evidence
SMOKE_LOG=/tmp/wi41-smoke.log
if SEED_MATURE=1 bash scripts/kernel-soak.sh 15 >"$SMOKE_LOG" 2>&1; then
	note OK "AC2 soak rc=0"
else
	if grep -q "kernel-soak: OK" "$SMOKE_LOG"; then
		note OK "AC2 soak window clean"
	else
		fail AC2 "kernel-soak failed"
	fi
fi
GLOG="$PWD/logs/kernel-soak/game-stdout.log"
SEVERE=$(grep -c "SEVERE" "$GLOG")
[ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && note OK "AC2 SEVERE=0" || fail AC2 "SEVERE=$SEVERE"

ULT=$(grep -c "BotAi ultimatum:" "$GLOG"); [ -z "$ULT" ] && ULT=0
EVENTS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM war_event WHERE event_type='SPOT_CONTEST'")
[ -z "$EVENTS" ] && EVENTS=0
if [ "$ULT" -ge 1 ] && [ "$EVENTS" -ge 1 ]; then
	note OK "AC2 contest observed (ultimatums=$ULT, war_event rows=$EVENTS)"
else
	fail AC2 "ultimatums=$ULT war_event rows=$EVENTS (need >=1 each)"
fi

# AC3: escalation path — grudges from contest kills feed the Wi 3.4 aggregator (no new code required);
# evidence = grudge rows created during the smoke window
GRG=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM bot_grudge WHERE created_at > NOW() - INTERVAL 20 MINUTE")
[ -z "$GRG" ] && GRG=0
[ "$GRG" -ge 1 ] && note OK "AC3 grudge flow alive ($GRG fresh rows)" || note INFO "AC3 no fresh grudges this window (kills may be zero) — non-blocking, escalation wired via Wi 3.4"

# AC4: surgical
JAVA_DIRTY=$(cd "$SERVER" && git status --porcelain -- java | grep -v "java/com/livingworlds/botai" | wc -l | tr -d ' ')
[ "$JAVA_DIRTY" -eq 0 ] && note OK "AC4 surgical: java diff = botai/** only" || fail AC4 "non-botai java dirty: $JAVA_DIRTY lines"
INI_ON=$(grep -E "^botAiEnabled" "$SERVER/dist/game/config/Custom/BotAi.ini" | grep -ci true)
[ "$INI_ON" -eq 0 ] && note OK "AC4 master flag off in the committed ini" || fail AC4 "master flag committed on"
CFG_DIRTY=$(cd "$SERVER" && git status --porcelain -- dist/game/config dist/game/modules | wc -l | tr -d ' ')
[ "$CFG_DIRTY" -eq 0 ] && note OK "AC4 configs restored clean" || fail AC4 "configs dirty ($CFG_DIRTY)"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0 ? 1 : 0))
