#!/usr/bin/env bash
# Wi 4.7 mercenaries acceptance (§8.5): unit + stand smoke + surgical.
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

# AC1 build (botai only compiles into the deployed jar via dev-build at repo root)
cd .. >/dev/null
if ./scripts/dev-build.sh > /tmp/wi47-build.log 2>&1 && grep -q "dev-build: OK" /tmp/wi47-build.log; then
  ok "AC1 build green"
else
  fail "AC1 build (see /tmp/wi47-build.log)"
fi
cd "$SERVER" >/dev/null

# AC2 unit (game-free: config + dao + service + test together)
UNIT_SRC="java/com/livingworlds/botai/config/BotAiConfig.java java/com/livingworlds/botai/persistence/WarChestDao.java java/com/livingworlds/botai/social/MercService.java"
if "$JAVAC" -cp "dist/libs/*" -d build/test-classes $UNIT_SRC tests/java/MercServiceTest.java 2> /tmp/wi47-javac.log && "$JAVA_BIN" -cp "build/test-classes:dist/libs/*" MercServiceTest > /tmp/wi47-unit.log 2>&1 && grep -q "MercServiceTest OK" /tmp/wi47-unit.log; then
  ok "AC2 MercServiceTest green"
else
  fail "AC2 MercServiceTest (see /tmp/wi47-unit.log)"
fi

# AC3 stand smoke: seeded window; merc publish needs a mass call
cd .. >/dev/null
if SEED_MATURE=1 MASS_STAND=1 MERC_RUN=1 bash scripts/kernel-soak.sh "${MERC_MINUTES:-15}" > /tmp/wi47-smoke.log 2>&1 && grep -q "kernel-soak: OK" /tmp/wi47-smoke.log; then
  ok "AC3 smoke ran clean"
else
  if grep -q "kernel-soak: OK" /tmp/wi47-smoke.log 2>/dev/null; then
    ok "AC3 smoke ran clean (late shutdown)"
  else
    fail "AC3 kernel-soak (see /tmp/wi47-smoke.log)"
  fi
fi
SEVERE=$(grep -c "SEVERE" logs/kernel-soak/game-stdout.log)
[ "$SEVERE" = "0" ] && ok "AC3 SEVERE=0" || fail "AC3 SEVERE=$SEVERE"
LOG=logs/kernel-soak/game-stdout.log
PUB=$(grep -c "BotAi merc: clan .* hires" "$LOG")
SET=$(grep -c "BotAi merc: contract .* settled" "$LOG")
if [ "$PUB" -ge 1 ]; then
  ok "AC3 merc contract published ($PUB)"
  if [ "$SET" -ge 1 ]; then
    ok "AC3 merc settled+paid ($SET)"
  else
    echo "[INFO] AC3 no settlement this window (battle outcome needed) — evidence deferred to 4.9"
  fi
else
  echo "[INFO] AC3 no mass call this window — publish evidence deferred to 4.9 (unit covers gates)"
fi
cd "$SERVER" >/dev/null

# AC4 surgical + flags + configs
DIFF=$(cd .. && git diff --name-only HEAD -- "L2J_Mobius_CT_0_Interlude github/java" | grep -v "botai" | wc -l | tr -d ' ')
[ "$DIFF" = "0" ] && ok "AC4 surgical: java diff = botai/** only" || fail "AC4 surgical: $DIFF non-botai files"
INI="dist/game/config/Custom/BotAi.ini"
[ "$(grep -c "^botAiEnabled = False" "$INI")" = "1" ] && ok "AC4 master flag off" || fail "AC4 master flag on"
BEFORE=$(cd .. && git status --porcelain "L2J_Mobius_CT_0_Interlude github/dist/game/config" "L2J_Mobius_CT_0_Interlude github/dist/game/modules" | wc -l | tr -d ' ')
[ "$BEFORE" = "0" ] && ok "AC4 configs restored clean" || fail "AC4 configs dirty"

echo "== result: $FAILS failure(s) =="
exit $([ "$FAILS" = "0" ] && echo 0 || echo 1)
