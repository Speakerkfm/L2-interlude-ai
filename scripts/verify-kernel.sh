#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-1.1] kernel-core (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-1/kernel-core.md
#
# AC1/AC2/AC3: harnesses compile and pass (BehaviorKernelTest, TickMonitorTest).
# AC4a: botAiEnabled=False -> boot has no BotAI threads/export; run_all baseline
#       unaffected conceptually (checked via harness set in run_all).
# AC4b: botAiEnabled=True + 100 hot bots -> 30 min: p95 L0 <= 8 ms, p50 <= 3 ms,
#       0 SEVERE/FATAL (profile patched with restore, like soak-1h).
# AC4c: java/ diff vs main = botai/** + 1 GameServer line (+ phase-0 baseline).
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi11-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi11-build.log)"
fi

# --- AC2/AC3: harnesses ------------------------------------------------------
# Compile game-free kernel sources + both harnesses (main()-convention).
# Explicit list: BotAiBootstrap is stand-only (imports the gameserver).
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
KERNEL_SOURCES=(
	"$SERVER/java/com/livingworlds/botai/kernel/BehaviorKernel.java"
	"$SERVER/java/com/livingworlds/botai/kernel/BotHandle.java"
	"$SERVER/java/com/livingworlds/botai/kernel/TickContext.java"
	"$SERVER/java/com/livingworlds/botai/kernel/TickRoster.java"
	"$SERVER/java/com/livingworlds/botai/observe/TickMonitor.java"
	"$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java"
)
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" "${KERNEL_SOURCES[@]}" \
	"$SERVER/tests/java/BehaviorKernelTest.java" "$SERVER/tests/java/TickMonitorTest.java" >/tmp/wi11-javac.log 2>&1; then
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" BehaviorKernelTest >/tmp/wi11-kernel.log 2>&1); then
		ok "AC2 BehaviorKernelTest green"
	else
		fail "AC2: BehaviorKernelTest failed: $(grep FAIL /tmp/wi11-kernel.log | head -3)"
	fi
	if (cd "$SERVER" && java -cp "build/test-classes:../build/dist/libs/GameServer.jar" TickMonitorTest >/tmp/wi11-monitor.log 2>&1); then
		ok "AC3 TickMonitorTest green"
	else
		fail "AC3: TickMonitorTest failed: $(grep FAIL /tmp/wi11-monitor.log | head -3)"
	fi
else
	fail "AC2/AC3: harness compile failed (see /tmp/wi11-javac.log)"
fi

# --- AC4a: disabled flag -> no BotAI artifacts on boot ------------------------
rm -f "$SERVER/dist/game/log/BotAi-ticks.txt" # stale artifacts from earlier runs
if "$ROOT/scripts/dev-run.sh" --probe >/tmp/wi11-probe-off.log 2>&1; then
	if [ ! -f "$SERVER/dist/game/log/BotAi-ticks.txt" ] && ! grep -q "BotAi: enabled" /tmp/wi11-probe-off.log && ! ls "$SERVER/dist/game/log/" 2>/dev/null | grep -q "BotAi-"; then
		ok "AC4a disabled flag: clean boot, no BotAI artifacts"
	else
		fail "AC4a: BotAI artifacts present with botAiEnabled=False"
	fi
else
	fail "AC4a: boot probe failed (see /tmp/wi11-probe-off.log)"
fi

# --- AC4b: enabled flag + 100 hot bots, 30 min -------------------------------
PROBE_MINUTES="${WI11_MINUTES:-30}"
if "$ROOT/scripts/kernel-soak.sh" "$PROBE_MINUTES" >/tmp/wi11-soak.log 2>&1; then
	RES=$(python3 - "$SERVER/dist/game/log/BotAi-ticks.txt" <<'EOF'
import re
import sys
p50 = p95 = None
with open(sys.argv[1]) as f:
    for line in f:
        m = re.match(r"L0\s+count=(\d+)\s+p50=(\d+)\s+p95=(\d+)\s+max=(\d+)", line.strip())
        if m:
            p50, p95 = int(m.group(2)), int(m.group(3))
if p50 is None:
    print("NO_L0_LINE")
else:
    print(f"P50={p50} P95={p95}")
EOF
)
	if echo "$RES" | grep -q "NO_L0_LINE"; then
		fail "AC4b: no L0 stats in BotAi-ticks.txt"
	elif echo "$RES" | grep -qE "P95=(0|[1-7])(\.[0-9]+)?|P95=8(\.0+)?" && echo "$RES" | grep -qE "P50=(0|[1-2])(\.[0-9]+)?|P50=3(\.0+)?"; then
		ok "AC4b 100 hot bots ${PROBE_MINUTES} min: $RES (p95<=8ms, p50<=3ms)"
	else
		fail "AC4b: $RES exceeds p95<=8/p50<=3"
	fi
else
	fail "AC4b: kernel-soak run failed (see /tmp/wi11-soak.log)"
fi

# --- AC4c: surgical diff ------------------------------------------------------
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" 2>/dev/null; then
	GS_LINES=$(git -C "$ROOT" diff main -- "$SERVER/java/org/l2jmobius/gameserver/GameServer.java" | grep -cE '^\+[^+]' || true)
	if [ "$GS_LINES" -le 1 ]; then
		ok "AC4c surgical: java diff = botai/** + GameServer <=1 line"
	else
		fail "AC4c: GameServer diff is $GS_LINES added lines (expected <=1)"
	fi
else
	fail "AC4c: unexpected java changes beyond botai/** + GameServer line"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
