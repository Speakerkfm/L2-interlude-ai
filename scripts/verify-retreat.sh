#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.5] retreat-antizerg (ATDD, spec docs/specs/phase-1/retreat-antizerg.md).
#
# AC1: build green.
# AC2: RetreatSignalTest (three §12.3 sources, boundaries, degenerate) + jitter bounds.
# AC3: OverkillTest (limit, denial, re-hold, party isolation, TTL free).
# AC4: SafePointTest (ray away, distance, determinism, coincident fallback).
# AC5: stand smoke 10 min (ASSIST mode with wounded synthetic parties): at
#      least one RETREAT -> REGROUP edge logged, focus share evidence intact,
#      0 SEVERE/FATAL.
# AC6: surgical + master flags + configs.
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi15-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi15-build.log)"
fi

# --- AC2-AC4: harnesses --------------------------------------------------------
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
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${SOURCES[@]}" \
	"$SERVER/tests/java/RetreatSignalTest.java" "$SERVER/tests/java/OverkillTest.java" "$SERVER/tests/java/SafePointTest.java" >/tmp/wi15-javac.log 2>&1; then
	for t in RetreatSignalTest OverkillTest SafePointTest; do
		if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" "$t" >/tmp/wi15-$t.log 2>&1); then
			ok "AC2-4 $t green"
		else
			fail "$t failed: $(grep FAIL /tmp/wi15-$t.log | head -3)"
		fi
	done
else
	fail "AC2-AC4: harness compile failed (see /tmp/wi15-javac.log)"
fi

# --- AC5: stand smoke with wounded parties ---------------------------------------
SMOKE_MINUTES="${WI15_MINUTES:-10}"
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
if ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$SMOKE_MINUTES" >/tmp/wi15-smoke.log 2>&1; then
	SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	EDGES=$(grep -c "BotAi FSM.*RETREAT -> REGROUP" "$SOAK_LOG" || true)
	SHARE=$(grep "BotAi assist: share=" "$SOAK_LOG" | tail -1 | sed -n 's/.*share=\([0-9.]*\)\/\([0-9]*\).*/\1/p')
	if [ "$EDGES" -ge 1 ] && [ -n "$SHARE" ] && awk -v s="$SHARE" 'BEGIN { exit !(s >= 0.8) }' && ! grep -q "SEVERE\|FATAL" "$SOAK_LOG"; then
		ok "AC5 retreat smoke ${SMOKE_MINUTES} min: RETREAT->REGROUP x$EDGES, share=$SHARE, 0 SEVERE/FATAL"
	else
		fail "AC5: edges=$EDGES share=$SHARE severe=$(grep -c SEVERE "$SOAK_LOG" || true)"
	fi
else
	fail "AC5: kernel-soak failed (see /tmp/wi15-smoke.log)"
fi

# --- AC6: surgical + master flags + configs --------------------------------------
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" 2>/dev/null; then
	GS_LINES=$(git -C "$ROOT" diff main -- "$SERVER/java/org/l2jmobius/gameserver/GameServer.java" | grep -cE '^\+[^+]' || true)
	[ "$GS_LINES" -le 1 ] && ok "AC6 surgical: java diff = botai/** + GameServer <=1 line" || fail "AC6: GameServer grew by $GS_LINES lines"
else
	fail "AC6: java/ touched outside botai/**"
fi
INI="$SERVER/dist/game/config/Custom/BotAi.ini"
BAD=$(grep -cE "^(botAiEnabled|botAiSelfTest|botAiAssistSelfTest) = True" "$INI" || true)
[ "$BAD" = "0" ] && ok "AC6 master flags off in the ini" || fail "AC6: $BAD master flag(s) left True"
CONFIG_AFTER=$(config_hash)
[ "$CONFIG_BEFORE" = "$CONFIG_AFTER" ] && ok "AC6 configs untouched by the run" || fail "AC6: configs changed by the run"

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
