#!/usr/bin/env bash
# Wi 4.8 activity windows acceptance (§9.5): unit + stand A/B (dead window
# blocks mass calls) + surgical.
set -u
cd "$(dirname "$0")/.."
SERVER="L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA=${JAVA_HOME:+$JAVA_HOME/bin/}
JAVAC="${JAVA}javac"
JAVA_BIN="${JAVA}java"
FAILS=0
fail() { echo "[FAIL] $1"; FAILS=$((FAILS+1)); }
ok() { echo "[OK] $1"; }

# AC1 build
cd .. >/dev/null
if ./scripts/dev-build.sh > /tmp/wi48-build.log 2>&1 && grep -q "dev-build: OK" /tmp/wi48-build.log; then
  ok "AC1 build green"
else
  fail "AC1 build (see /tmp/wi48-build.log)"
fi
cd "$SERVER" >/dev/null

# AC2 unit
if "$JAVAC" -cp "dist/libs/*" -d build/test-classes java/com/livingworlds/botai/director/ActivityWindows.java tests/java/ActivityWindowsTest.java && "$JAVA_BIN" -cp "build/test-classes:dist/libs/*" ActivityWindowsTest > /tmp/wi48-unit.log 2>&1 && grep -q "ActivityWindowsTest OK" /tmp/wi48-unit.log; then
  ok "AC2 ActivityWindowsTest green"
else
  fail "AC2 ActivityWindowsTest (see /tmp/wi48-unit.log)"
fi

# AC3 stand: dead window (WINDOWS_STAND=1 forces a prime window that excludes
# the current hour) — mass gate must block and log, no mass call lines.
cd .. >/dev/null
if SEED_MATURE=1 MASS_STAND=1 WINDOWS_STAND=1 bash scripts/kernel-soak.sh "${WINDOWS_MINUTES:-12}" > /tmp/wi48-smoke.log 2>&1 && grep -q "kernel-soak: OK" /tmp/wi48-smoke.log; then
  ok "AC3 smoke ran clean"
else
  if grep -q "kernel-soak: OK" /tmp/wi48-smoke.log 2>/dev/null; then
    ok "AC3 smoke ran clean (late shutdown)"
  else
    fail "AC3 kernel-soak (see /tmp/wi48-smoke.log)"
  fi
fi
LOG=logs/kernel-soak/game-stdout.log
SEVERE=$(grep -c "SEVERE" "$LOG")
[ "$SEVERE" = "0" ] && ok "AC3 SEVERE=0" || fail "AC3 SEVERE=$SEVERE"
BLOCKED=$(grep -c "BotAi windows: mass events blocked" "$LOG")
CALLS=$(grep -c "BotAi mass: clan .* calls clan" "$LOG")
STATUS=$(grep -c "BotAi windows: hour=" "$LOG")
if [ "$BLOCKED" -ge 1 ] && [ "$CALLS" = "0" ]; then
  ok "AC3 dead window blocks mass (blocked=$BLOCKED, calls=$CALLS)"
else
  fail "AC3 dead window (blocked=$BLOCKED calls=$CALLS status=$STATUS)"
fi
[ "$STATUS" -ge 1 ] && ok "AC3 window status lines ($STATUS)" || fail "AC3 no window status lines"
cd "$SERVER" >/dev/null

# AC4 surgical + flags + configs
DIFF=$(cd .. && git diff --name-only HEAD -- "L2J_Mobius_CT_0_Interlude github/java" | grep -v "botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && ok "AC4 surgical: java diff = botai/** only" || fail "AC4 surgical: $DIFF non-botai files"
INI="dist/game/config/Custom/BotAi.ini"
[ "$(grep -c "^botAiEnabled = False" "$INI")" = "1" ] && ok "AC4 master flag off" || fail "AC4 master flag on"
DIRTY=$(cd .. && git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game/config" "L2J_Mobius_CT_0_Interlude github/dist/game/modules" | wc -l | tr -d ' ')
[ "$DIRTY" = "0" ] && ok "AC4 configs restored clean" || fail "AC4 configs dirty"

echo "== result: $FAILS failure(s) =="
exit $([ "$FAILS" = "0" ] && echo 0 || echo 1)
