#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.7] event-bus (ATDD, spec docs/specs/phase-1/event-bus.md).
#
# AC1: build green.
# AC2: EventBusTest (delivery/isolation/counters/concurrency/JSON).
# AC3: stand smoke 10 min (ASSIST mode): BotAi-events.jsonl >=100 lines with
#      >=4 distinct types, "BotAi events:" metrics line, 0 SEVERE/FATAL.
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi17-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi17-build.log)"
fi

# --- AC2: harness -------------------------------------------------------------
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
SOURCES=(
	"$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java"
	"$SERVER/java/com/livingworlds/botai/events/BotEventType.java"
	"$SERVER/java/com/livingworlds/botai/events/BotEvent.java"
	"$SERVER/java/com/livingworlds/botai/events/BotEventBus.java"
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${SOURCES[@]}" \
	"$SERVER/tests/java/EventBusTest.java" >/tmp/wi17-javac.log 2>&1; then
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" EventBusTest >/tmp/wi17-bus.log 2>&1); then
		ok "AC2 EventBusTest green"
	else
		fail "AC2: EventBusTest failed: $(grep FAIL /tmp/wi17-bus.log | head -3)"
	fi
else
	fail "AC2: harness compile failed (see /tmp/wi17-javac.log)"
fi

# --- AC3: stand smoke ------------------------------------------------------------
SMOKE_MINUTES="${WI17_MINUTES:-10}"
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)
if ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$SMOKE_MINUTES" >/tmp/wi17-smoke.log 2>&1; then
	SOAK_LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	EVENTS="$SERVER/dist/game/log/BotAi-events.jsonl"
	LINES=0
	TYPES=0
	[ -f "$EVENTS" ] && LINES=$(wc -l < "$EVENTS" | tr -d ' ')
	[ -f "$EVENTS" ] && TYPES=$(grep -o '"type":"[A-Z_]*"' "$EVENTS" | sort -u | wc -l | tr -d ' ')
	if [ "$LINES" -ge 100 ] && [ "$TYPES" -ge 4 ] && grep -q "BotAi events:" "$SOAK_LOG" && ! grep -q "SEVERE\|FATAL" "$SOAK_LOG"; then
		ok "AC3 events smoke ${SMOKE_MINUTES} min: lines=$LINES types=$TYPES, metrics line present, 0 SEVERE/FATAL"
	else
		fail "AC3: lines=$LINES types=$TYPES metrics=$(grep -c "BotAi events:" "$SOAK_LOG" || true) severe=$(grep -c SEVERE "$SOAK_LOG" || true)"
	fi
else
	fail "AC3: kernel-soak failed (see /tmp/wi17-smoke.log)"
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
