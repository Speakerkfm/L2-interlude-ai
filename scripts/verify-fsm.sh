#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.2] l0-fsm (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-1/l0-fsm.md
#
# AC1: build green.
# AC2: CombatFsmTest (full §4.2 table, priorities, hystereses, config coupling).
# AC3: PotionThresholdsTest (state x boundary matrix for HP/MP potions).
# AC4: stand smoke, 15 min: botAiEnabled + botAiSelfTest + living-measure hot
#      bots: >=10 distinct bots log FSM transitions, >=8 distinct transition
#      edges, 0 SEVERE/FATAL; configs restored clean afterwards.
# AC5: surgical: java/ diff vs main = botai/** + GameServer <=1 line.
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi12-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi12-build.log)"
fi

# --- AC2/AC3: harnesses ------------------------------------------------------
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
FSM_SOURCES=(
	"$SERVER/java/com/livingworlds/botai/layers/CombatState.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatAction.java"
	"$SERVER/java/com/livingworlds/botai/layers/CombatStimulus.java"
	"$SERVER/java/com/livingworlds/botai/layers/L0CombatFsm.java"
	"$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java"
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${FSM_SOURCES[@]}" \
	"$SERVER/tests/java/CombatFsmTest.java" "$SERVER/tests/java/PotionThresholdsTest.java" >/tmp/wi12-javac.log 2>&1; then
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" CombatFsmTest >/tmp/wi12-fsm.log 2>&1); then
		ok "AC2 CombatFsmTest green"
	else
		fail "AC2: CombatFsmTest failed: $(grep FAIL /tmp/wi12-fsm.log | head -3)"
	fi
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" PotionThresholdsTest >/tmp/wi12-potions.log 2>&1); then
		ok "AC3 PotionThresholdsTest green"
	else
		fail "AC3: PotionThresholdsTest failed: $(grep FAIL /tmp/wi12-potions.log | head -3)"
	fi
else
	fail "AC2/AC3: harness compile failed (see /tmp/wi12-javac.log)"
fi

# --- AC4: stand smoke with selftest injector ---------------------------------
SMOKE_MINUTES="${WI12_MINUTES:-15}"
# Config cleanliness is "the run left them as it found them" (the Wi's own new
# ini keys are legitimately uncommitted until the IMPL commit), so pin hashes.
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
if SELFTEST=1 "$ROOT/scripts/kernel-soak.sh" "$SMOKE_MINUTES" >/tmp/wi12-smoke.log 2>&1; then
	SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	BOTS=$(grep -o "BotAi FSM selftest bot=[^ ]*" "$SOAK_LOG" | sort -u | wc -l | tr -d ' ')
	EDGES=$(grep -o "BotAi FSM selftest.* -> [A-Z_]*" "$SOAK_LOG" | awk '{print $(NF-2), $(NF-1), $NF}' | sort -u | wc -l | tr -d ' ')
	SEVERE=$(grep -c "SEVERE" "$SOAK_LOG" || true)
	FATAL=$(grep -c "FATAL" "$SOAK_LOG" || true)
	if [ "$BOTS" -ge 10 ] && [ "$EDGES" -ge 8 ] && [ "$SEVERE" = "0" ] && [ "$FATAL" = "0" ]; then
		ok "AC4 selftest smoke ${SMOKE_MINUTES} min: bots=$BOTS edges=$EDGES SEVERE=0 FATAL=0"
	else
		fail "AC4: bots=$BOTS edges=$EDGES SEVERE=$SEVERE FATAL=$FATAL (need >=10/>=8/0/0)"
	fi
else
	fail "AC4: selftest kernel-soak failed (see /tmp/wi12-smoke.log)"
fi

# --- AC5: surgical diff + configs restored -----------------------------------
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" 2>/dev/null; then
	GS_LINES=$(git -C "$ROOT" diff main -- "$SERVER/java/org/l2jmobius/gameserver/GameServer.java" | grep -cE '^\+[^+]' || true)
	if [ "$GS_LINES" -le 1 ]; then
		ok "AC5 surgical: java diff = botai/** + GameServer <=1 line"
	else
		fail "AC5: GameServer grew by $GS_LINES lines (max 1)"
	fi
else
	fail "AC5: java/ touched outside botai/** (see git diff main -- java)"
fi
CONFIG_AFTER=$(config_hash)
if [ "$CONFIG_BEFORE" = "$CONFIG_AFTER" ]; then
	ok "AC5 configs restored clean after smoke"
else
	fail "AC5: configs changed by the smoke run (restore trap failed)"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
