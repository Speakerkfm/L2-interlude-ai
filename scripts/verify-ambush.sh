#!/usr/bin/env bash
# Wi 2.5 ambush acceptance: units, positive smoke (low threshold -> ambushes
# visible in the log/journal) and a negative control (threshold 2.0 -> none).
# Usage: [WI25_MINUTES=15] scripts/verify-ambush.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
WI25_MINUTES="${WI25_MINUTES:-15}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then fail "another stand run holds the lock"; echo "== result: 1 failure(s) =="; exit 1; fi

# Pre-flight: a dirty stand poisons every backup-restore check downstream
# (incident: an uncommitted botAiAssistSelfTest=True made the negative
# control run with synthetic encounters).
if grep -q "^botAiEnabled = True\|^botAiSelfTest = True\|^botAiAssistSelfTest = True" "$SERVER/dist/game/config/Custom/BotAi.ini"; then
	fail "pre-flight: stand config dirty (selftest flags on) — restore committed state first"
	echo "== result: 1 failure(s) =="; exit 1
fi

CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)

# AC1: build
if "$ROOT/scripts/dev-build.sh" >/tmp/wi25-build.log 2>&1; then ok "AC1 build green"; else fail "AC1 build"; fi

# AC2: unit harness
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes java/com/livingworlds/botai/mind/AmbushRoll.java java/com/livingworlds/botai/config/BotAiConfig.java tests/java/AmbushRollTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" AmbushRollTest | tail -1 | grep -q "OK (0 failures)"; then
	ok "AC2 AmbushRollTest green"
else
	fail "AC2 AmbushRollTest"
fi

# AC3: positive smoke — the ambush→combat cascade via the synthetic encounter
# path (ASSIST). The roll itself is unit-pinned; REAL encounters are blocked
# until Wi 2.6 gives hot bots a movement driver (documented deviation: hot
# bots stand at materialization spots — "Stuck?" warnings — so foreign
# parties never enter the attention radius).
if AMBUSH_THRESHOLD=0.1 ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$WI25_MINUTES" >/tmp/wi25-smoke1.log 2>&1; then
	LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	AMBUSCHES=$(grep -c "BotAi ambush:" "$LOG" || true)
	EVENTS=$(grep -o "AMBUSH_STARTED=[0-9]*" "$LOG" | tail -1 | cut -d= -f2)
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	if [ "${AMBUSCHES:-0}" -ge 5 ] && [ "${EVENTS:-0}" -ge 5 ] && [ "${SEVERE:-1}" = "0" ]; then ok "AC3 ambush cascade fired (rolls logged=$AMBUSCHES events=$EVENTS), SEVERE=0"; else fail "AC3 rolls=${AMBUSCHES:-0} events=${EVENTS:-0} SEVERE=${SEVERE:-?}"; fi
else
	fail "AC3 positive soak (see /tmp/wi25-smoke1.log)"
fi

# AC4: negative control — threshold 2.0 (unreachable), 10 min, zero ambushes
if AMBUSH_THRESHOLD=2.0 "$ROOT/scripts/kernel-soak.sh" 10 >/tmp/wi25-smoke2.log 2>&1; then
	LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	AMBUSCHES=$(grep -c "BotAi ambush:" "$LOG" || true)
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	if [ "${AMBUSCHES:-1}" = "0" ] && [ "${SEVERE:-1}" = "0" ]; then ok "AC4 control: zero ambushes at threshold 2.0"; else fail "AC4 ambushes=${AMBUSCHES:-?} SEVERE=${SEVERE:-?}"; fi
else
	fail "AC4 control soak (see /tmp/wi25-smoke2.log)"
fi

# AC5: surgical + configs + flag
if git -C "$ROOT" diff --quiet main -- ":(exclude)$SERVER/java/com/livingworlds/botai" ":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" -- "$SERVER/java"; then
	ok "AC5 surgical"
else
	fail "AC5: java/ touched outside botai/**"
fi
grep -q "^botAiEnabled = False" "$SERVER/dist/game/config/Custom/BotAi.ini" && ok "AC5 master flag off" || fail "AC5 master flag on"
[ "$(config_hash)" = "$CONFIG_BEFORE" ] && ok "AC5 configs restored" || fail "AC5 configs dirty"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0))
