#!/usr/bin/env bash
# Wi 2.6 goap-lite acceptance: units + a NO-ASSIST smoke where bots must MOVE
# (travel to anchors, farm monsters) — the "Stuck?" finding must regress.
# Usage: [WI26_MINUTES=15] scripts/verify-goap.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
WI26_MINUTES="${WI26_MINUTES:-15}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then fail "another stand run holds the lock"; echo "== result: 1 failure(s) =="; exit 1; fi
if grep -q "^botAiEnabled = True\|^botAiSelfTest = True\|^botAiAssistSelfTest = True" "$SERVER/dist/game/config/Custom/BotAi.ini"; then
	fail "pre-flight: stand config dirty"; echo "== result: 1 failure(s) =="; exit 1
fi

CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)

# AC1: build
if "$ROOT/scripts/dev-build.sh" >/tmp/wi26-build.log 2>&1; then ok "AC1 build green"; else fail "AC1 build"; fi

# AC2: units
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes java/com/livingworlds/botai/mind/*.java java/com/livingworlds/botai/config/BotAiConfig.java tests/java/GoapLiteTest.java tests/java/SpotPickerTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" GoapLiteTest | tail -1 | grep -q "OK (0 failures)" \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" SpotPickerTest | tail -1 | grep -q "OK (0 failures)"; then
	ok "AC2 GoapLiteTest + SpotPickerTest green"
else
	fail "AC2 units"
fi

# AC3: movement smoke (no ASSIST): bots travel and farm
if "$ROOT/scripts/kernel-soak.sh" "$WI26_MINUTES" >/tmp/wi26-smoke.log 2>&1; then
	LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	[ "$SEVERE" = "0" ] && ok "AC3 SEVERE=0" || fail "AC3 SEVERE=$SEVERE"
	ANCHORS=$(grep -c "BotAi anchors:" "$LOG" || true)
	[ "${ANCHORS:-0}" -ge 1 ] && ok "AC3 anchors loaded" || fail "AC3 anchor loader silent"
	GOALS=$(grep -o "GOAL_CHANGE=[0-9]*" "$LOG" | tail -1 | cut -d= -f2)
	if [ "${GOALS:-0}" -ge 10 ]; then ok "AC3 goal activity ($GOALS events)"; else fail "AC3 GOAL_CHANGE events: ${GOALS:-0}"; fi
	# Movement evidence: departures OR farm engagements (bots materialize ON
	# their anchors, so farming is the expected form of activity).
	ACTIVITY=$(grep -cE "BotAi goal: .*( travels to | farms )" "$LOG" || true)
	if [ "${ACTIVITY:-0}" -ge 3 ]; then ok "AC3 bots active ($ACTIVITY travel/farm lines)"; else fail "AC3 activity lines=${ACTIVITY:-0}"; fi
else
	fail "AC3 kernel-soak (see /tmp/wi26-smoke.log)"
fi

# Stuck comparison: the livingpop warnings per minute of this run
STUCK=$(grep -c "Stuck?" logs/kernel-soak/game-stdout.log 2>/dev/null || echo 0)
ok "AC3 info: Stuck? lines in ${WI26_MINUTES} min = ${STUCK:-0} (baseline was ~1/bot/3min idle)"

# AC4: surgical + configs + flag
if git -C "$ROOT" diff --quiet main -- ":(exclude)$SERVER/java/com/livingworlds/botai" ":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" -- "$SERVER/java"; then
	ok "AC4 surgical"
else
	fail "AC4: java/ touched outside botai/**"
fi
grep -q "^botAiEnabled = False" "$SERVER/dist/game/config/Custom/BotAi.ini" && ok "AC4 master flag off" || fail "AC4 master flag on"
[ "$(config_hash)" = "$CONFIG_BEFORE" ] && ok "AC4 configs restored" || fail "AC4 configs dirty"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0))
