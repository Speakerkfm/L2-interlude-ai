#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.3] l1-scoring (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-1/l1-scoring.md
#
# AC1: build green.
# AC2: L1ScoringTest (weights flip winners, filters precede scoring, config
#      coupling, degenerate inputs).
# AC3: stand smoke 10 min (botAiEnabled + living-measure, NO selftest): L1
#      scan runs (first-scan INFO present), 0 SEVERE/FATAL.
# AC4: surgical diff + configs unchanged by the run (pre/post hashes).
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

# --- AC1: build -------------------------------------------------------------
if "$ROOT/scripts/dev-build.sh" >/tmp/wi13-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi13-build.log)"
fi

# --- AC2: harness -------------------------------------------------------------
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
L1_SOURCES=(
	"$SERVER/java/com/livingworlds/botai/layers/CombatState.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatAction.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatStimulus.java"
	"$SERVER/java/com/livingworlds/botai/layers/L0CombatFsm.java"
	"$SERVER/java/com/livingworlds/botai/layers/SelfTestScripts.java"
	"$SERVER/java/com/livingworlds/botai/layers/HostilityReason.java"
	"$SERVER/java/com/livingworlds/botai/layers/TargetFacts.java"
	"$SERVER/java/com/livingworlds/botai/layers/L1TargetScoring.java"
	"$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java"
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${L1_SOURCES[@]}" \
	"$SERVER/tests/java/L1ScoringTest.java" >/tmp/wi13-javac.log 2>&1; then
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" L1ScoringTest >/tmp/wi13-l1.log 2>&1); then
		ok "AC2 L1ScoringTest green"
	else
		fail "AC2: L1ScoringTest failed: $(grep FAIL /tmp/wi13-l1.log | head -3)"
	fi
else
	fail "AC2: harness compile failed (see /tmp/wi13-javac.log)"
fi

# --- AC3: stand smoke, L1 scanning live ---------------------------------------
SMOKE_MINUTES="${WI13_MINUTES:-10}"
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
if "$ROOT/scripts/kernel-soak.sh" "$SMOKE_MINUTES" >/tmp/wi13-smoke.log 2>&1; then
	SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	if grep -q "BotAi L1: first scan" "$SOAK_LOG" && ! grep -q "SEVERE" "$SOAK_LOG" && ! grep -q "FATAL" "$SOAK_LOG"; then
		ok "AC3 L1 smoke ${SMOKE_MINUTES} min: scans ran, 0 SEVERE/FATAL"
	else
		fail "AC3: no L1 scan line or errors (first-scan: $(grep -c "BotAi L1: first scan" "$SOAK_LOG" 2>/dev/null || echo 0), SEVERE=$(grep -c SEVERE "$SOAK_LOG" || true))"
	fi
else
	fail "AC3: kernel-soak failed (see /tmp/wi13-smoke.log)"
fi

# --- AC4: surgical + configs untouched by the run ------------------------------
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" 2>/dev/null; then
	GS_LINES=$(git -C "$ROOT" diff main -- "$SERVER/java/org/l2jmobius/gameserver/GameServer.java" | grep -cE '^\+[^+]' || true)
	[ "$GS_LINES" -le 1 ] && ok "AC4 surgical: java diff = botai/** + GameServer <=1 line" || fail "AC4: GameServer grew by $GS_LINES lines"
else
	fail "AC4: java/ touched outside botai/**"
fi
CONFIG_AFTER=$(config_hash)
[ "$CONFIG_BEFORE" = "$CONFIG_AFTER" ] && ok "AC4 configs untouched by the run" || fail "AC4: configs changed by the run"

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
