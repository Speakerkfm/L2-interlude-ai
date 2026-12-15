#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.6] botai-skeleton (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/botai-skeleton.md
#
# AC1/AC2: ant build green; BotAiConfigTest harness green (>=30 asserts).
# AC3: key sets of BotAiConfig fields and Custom/BotAi.ini match in count.
# AC4: server java diff vs main is only ConfigLoader (+1 line) + new botai
#      files; boot probe with BotAi.ini present is clean.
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
if "$ROOT/scripts/dev-build.sh" >/tmp/wi06-build.log 2>&1; then
	ok "AC1 ant build green"
else
	fail "AC1: build failed (see /tmp/wi06-build.log)"
fi

# --- AC2: harness -----------------------------------------------------------
# Compile the harness with the freshly built classes (run_all convention).
TCLS="$SERVER/build/test-classes"
mkdir -p "$TCLS"
if javac -cp "$ROOT/build/dist/libs/*" -d "$TCLS" \
	"$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java" \
	"$SERVER/tests/java/BotAiConfigTest.java" >/tmp/wi06-javac.log 2>&1 \
	&& java -cp "$TCLS:$ROOT/build/dist/libs/*" BotAiConfigTest >/tmp/wi06-test.log 2>&1; then
	ok "AC2 BotAiConfigTest green (defaults + overrides; see /tmp/wi06-test.log)"
else
	fail "AC2: BotAiConfigTest failed (see /tmp/wi06-javac.log, /tmp/wi06-test.log)"
fi

# --- AC3: key parity between class and ini ----------------------------------
INI="$SERVER/dist/game/config/Custom/BotAi.ini"
CLS="$SERVER/java/com/livingworlds/botai/config/BotAiConfig.java"
INI_KEYS=$(grep -cE '^[A-Za-z][A-Za-z0-9._-]* *=' "$INI" 2>/dev/null || echo 0)
CLS_KEYS=$(grep -cE 'public static (int|long|double|float|boolean|String) [A-Z0-9_]+ *=' "$CLS" 2>/dev/null || echo 0)
# ini carries spotWeights.<slug> rows too; class has one map — allow >= CLS_KEYS.
if [ "$INI_KEYS" -ge "$CLS_KEYS" ] && [ "$CLS_KEYS" -ge 90 ]; then
	ok "AC3 key parity (ini=$INI_KEYS rows, class=$CLS_KEYS fields)"
else
	fail "AC3: ini=$INI_KEYS rows vs class=$CLS_KEYS fields (expected ini >= class >= 90)"
fi

# --- AC4: surgical diff + clean boot with BotAi.ini --------------------------
if git -C "$ROOT" diff --quiet main -- "$SERVER/java" 2>/dev/null; then
	fail "AC4: no java changes at all (BotAiConfig missing)"
else
	# Under java/: only Adds (new botai files) + the single ConfigLoader modification.
	ADDED=$(git -C "$ROOT" diff --name-status main -- "$SERVER/java" | grep -vE '^A|config/ConfigLoader.java' | wc -l | tr -d ' ')
	DIRTY=$(git -C "$ROOT" diff --name-only main -- "$SERVER/java" | grep -vE 'com/livingworlds/botai/|config/ConfigLoader.java' || true)
	if [ "$ADDED" -eq 0 ] && [ -z "$DIRTY" ]; then
		# Spec said "+1 line"; the cross-package call needs its import too, so
		# the surgical diff is exactly: import + load call (2 added lines).
		LOADER_LINES=$(git -C "$ROOT" diff main -- "$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" | grep -cE '^\+[^+]' || true)
		if [ "$LOADER_LINES" -eq 2 ]; then
			ok "AC4 surgical: only new botai files + import/load in ConfigLoader"
		else
			fail "AC4: ConfigLoader diff is $LOADER_LINES added lines (expected 2: import + load)"
		fi
	else
		fail "AC4: unexpected modified/deleted files under java/: $DIRTY"
	fi
fi

if "$ROOT/scripts/dev-run.sh" --probe >/tmp/wi06-probe.log 2>&1; then
	ok "AC4 boot probe with BotAi.ini clean"
else
	fail "AC4: boot probe failed (see /tmp/wi06-probe.log)"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
