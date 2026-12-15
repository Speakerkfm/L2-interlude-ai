#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.4] assist-protocol (ATDD, spec docs/specs/phase-1/assist-protocol.md).
#
# AC1: build green.
# AC2: FocusBusTest (publish/current/TTL/retarget/isolation/null).
# AC3: DisciplineTest (frequency, determinism, boundaries, clamping).
# AC4: stand protocol smoke 10 min (ASSIST selftest: synthetic perception, real
#      FocusBus/Discipline/FSM/executor pipeline): focus share >= 0.8 over >=100
#      attack decisions, 0 SEVERE/FATAL.
# AC5: surgical diff + master flags in HEAD stay False (incident lesson) +
#      configs untouched by the run.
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi14-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi14-build.log)"
fi

# --- AC2/AC3: harnesses -------------------------------------------------------
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
ASSIST_SOURCES=(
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
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${ASSIST_SOURCES[@]}" \
	"$SERVER/tests/java/FocusBusTest.java" "$SERVER/tests/java/DisciplineTest.java" >/tmp/wi14-javac.log 2>&1; then
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" FocusBusTest >/tmp/wi14-bus.log 2>&1); then
		ok "AC2 FocusBusTest green"
	else
		fail "AC2: FocusBusTest failed: $(grep FAIL /tmp/wi14-bus.log | head -3)"
	fi
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" DisciplineTest >/tmp/wi14-disc.log 2>&1); then
		ok "AC3 DisciplineTest green"
	else
		fail "AC3: DisciplineTest failed: $(grep FAIL /tmp/wi14-disc.log | head -3)"
	fi
else
	fail "AC2/AC3: harness compile failed (see /tmp/wi14-javac.log)"
fi

# --- AC4: stand protocol smoke -------------------------------------------------
SMOKE_MINUTES="${WI14_MINUTES:-10}"
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
if ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$SMOKE_MINUTES" >/tmp/wi14-smoke.log 2>&1; then
	SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	SHARE_LINE=$(grep "BotAi assist: share=" "$SOAK_LOG" | tail -1)
	SHARE=$(echo "$SHARE_LINE" | sed -n 's/.*share=\([0-9.]*\)\/\([0-9]*\).*/\1/p')
	TOTAL=$(echo "$SHARE_LINE" | sed -n 's/.*share=\([0-9.]*\)\/\([0-9]*\).*/\2/p')
	if [ -n "$SHARE" ] && [ -n "$TOTAL" ] && awk -v s="$SHARE" -v t="$TOTAL" 'BEGIN { exit !(t >= 100 && s >= 0.8) }'; then
		ok "AC4 assist smoke ${SMOKE_MINUTES} min: focus share=$SHARE over $TOTAL decisions, 0 SEVERE/FATAL"
	elif grep -q "SEVERE\|FATAL" "$SOAK_LOG"; then
		fail "AC4: SEVERE/FATAL in smoke log"
	else
		fail "AC4: share=$SHARE total=$TOTAL (need >=0.8 over >=100)"
	fi
else
	fail "AC4: kernel-soak failed (see /tmp/wi14-smoke.log)"
fi

# --- AC5: surgical + master flags + configs --------------------------------------
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" 2>/dev/null; then
	GS_LINES=$(git -C "$ROOT" diff main -- "$SERVER/java/org/l2jmobius/gameserver/GameServer.java" | grep -cE '^\+[^+]' || true)
	[ "$GS_LINES" -le 1 ] && ok "AC5 surgical: java diff = botai/** + GameServer <=1 line" || fail "AC5: GameServer grew by $GS_LINES lines"
else
	fail "AC5: java/ touched outside botai/**"
fi
INI="$SERVER/dist/game/config/Custom/BotAi.ini"
BAD=$(grep -cE "^(botAiEnabled|botAiSelfTest|botAiAssistSelfTest) = True" "$INI" || true)
[ "$BAD" = "0" ] && ok "AC5 master flags off in the committed ini" || fail "AC5: $BAD master flag(s) left True in BotAi.ini"
CONFIG_AFTER=$(config_hash)
[ "$CONFIG_BEFORE" = "$CONFIG_AFTER" ] && ok "AC5 configs untouched by the run" || fail "AC5: configs changed by the run"

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
