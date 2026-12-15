#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.6] pursue (ATDD, spec docs/specs/phase-1/pursue.md).
#
# AC1: build green.
# AC2: PursuitTest (decision matrix, boundary at pursuitMaxSec, degenerate).
# AC3: stand smoke 10 min (ASSIST mode, blinking synthetic targets): >=1
#      "BotAi pursue" chase line and >=1 break-off, focus share >= 0.8,
#      0 SEVERE/FATAL.
# AC4: surgical + master flags + configs.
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi16-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi16-build.log)"
fi

# --- AC2: harness -------------------------------------------------------------
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
SOURCES=(
	"$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatState.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatAction.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatStimulus.java"
	"$SERVER/java/com/livingworlds/botai/layers/L0CombatFsm.java"
	"$SERVER/java/com/livingworlds/botai/layers/SelfTestScripts.java"
	"$SERVER/java/com/livingworlds/botai/layers/HostilityReason.java"
	"$SERVER/java/com/livingworlds/botai/layers/TargetFacts.java"
	"$SERVER/java/com/livingworlds/botai/layers/L1TargetScoring.java"
	"$SERVER/java/com/livingworlds/botai/layers/FocusBus.java"
	"$SERVER/java/com/livingworlds/botai/layers/Discipline.java"
	"$SERVER/java/com/livingworlds/botai/layers/RetreatSignal.java"
	"$SERVER/java/com/livingworlds/botai/layers/EngageJitter.java"
	"$SERVER/java/com/livingworlds/botai/layers/SafePoint.java"
	"$SERVER/java/com/livingworlds/botai/layers/Pursuit.java"
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${SOURCES[@]}" \
	"$SERVER/tests/java/PursuitTest.java" >/tmp/wi16-javac.log 2>&1; then
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" PursuitTest >/tmp/wi16-pursue.log 2>&1); then
		ok "AC2 PursuitTest green"
	else
		fail "AC2: PursuitTest failed: $(grep FAIL /tmp/wi16-pursue.log | head -3)"
	fi
else
	fail "AC2: harness compile failed (see /tmp/wi16-javac.log)"
fi

# --- AC3: stand smoke with blinking targets -------------------------------------
SMOKE_MINUTES="${WI16_MINUTES:-10}"
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
if ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$SMOKE_MINUTES" >/tmp/wi16-smoke.log 2>&1; then
	SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	CHASES=$(grep -c "BotAi pursue:.*chasing" "$SOAK_LOG" || true)
	BREAKS=$(grep -c "BotAi pursue:.*broke off" "$SOAK_LOG" || true)
	SHARE=$(grep "BotAi assist: share=" "$SOAK_LOG" | tail -1 | sed -n 's/.*share=\([0-9.]*\)\/\([0-9]*\).*/\1/p')
	if [ "$CHASES" -ge 1 ] && [ "$BREAKS" -ge 1 ] && [ -n "$SHARE" ] && awk -v s="$SHARE" 'BEGIN { exit !(s >= 0.8) }' && ! grep -q "SEVERE\|FATAL" "$SOAK_LOG"; then
		ok "AC3 pursue smoke ${SMOKE_MINUTES} min: chases=$CHASES breaks=$BREAKS share=$SHARE, 0 SEVERE/FATAL"
	else
		fail "AC3: chases=$CHASES breaks=$BREAKS share=$SHARE severe=$(grep -c SEVERE "$SOAK_LOG" || true)"
	fi
else
	fail "AC3: kernel-soak failed (see /tmp/wi16-smoke.log)"
fi

# --- AC4: surgical + master flags + configs --------------------------------------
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
INI="$SERVER/dist/game/config/Custom/BotAi.ini"
BAD=$(grep -cE "^(botAiEnabled|botAiSelfTest|botAiAssistSelfTest) = True" "$INI" || true)
[ "$BAD" = "0" ] && ok "AC4 master flags off in the ini" || fail "AC4: $BAD master flag(s) left True"
CONFIG_AFTER=$(config_hash)
[ "$CONFIG_BEFORE" = "$CONFIG_AFTER" ] && ok "AC4 configs untouched by the run" || fail "AC4: configs changed by the run"

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
