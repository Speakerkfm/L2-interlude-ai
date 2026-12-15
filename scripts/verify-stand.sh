#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.1] dev-stand (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/dev-stand.md
#
# AC1: scripts/dev-build.sh exits 0, gameserver jar produced.
# AC2: dev schema l2jmobiusinterlude_dev exists with > 30 tables.
# AC3: scripts/dev-run.sh --probe boots gameserver: readiness marker present,
#      no SEVERE/FATAL during boot, process alive until stopped by probe.
# AC4: boot probe is reproducible (second consecutive probe also passes).
# AC5: working tree vs main: no changes under server java/ or dist/game/data.
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
DEV_DB="l2jmobiusinterlude_dev"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

echo "== Wi 0.1 dev-stand acceptance =="

# --- AC1: build -------------------------------------------------------------
if "$ROOT/scripts/dev-build.sh" >/tmp/wi01-build.log 2>&1; then
	# build.xml (${build}=../build) emits jars to repo-root build/dist/libs.
	JAR="$(ls "$ROOT"/build/dist/libs/*.jar 2>/dev/null | head -1)"
	if [ -n "$JAR" ]; then ok "AC1 build ($JAR)"; else fail "AC1: build exited 0 but no jar in $ROOT/build/dist/libs"; fi
else
	fail "AC1: dev-build.sh failed (see /tmp/wi01-build.log)"
fi

# --- AC2: dev schema --------------------------------------------------------
TABLES="$(mysql -uroot -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DEV_DB';" 2>/dev/null || echo -1)"
if [ "$TABLES" -gt 30 ] 2>/dev/null; then
	ok "AC2 dev schema ($TABLES tables)"
else
	fail "AC2: dev schema $DEV_DB has [$TABLES] tables (expected > 30)"
fi

# --- AC3 + AC4: boot probe, twice -------------------------------------------
for ROUND in 1 2; do
	if "$ROOT/scripts/dev-run.sh" --probe >/tmp/wi01-probe-$ROUND.log 2>&1; then
		ok "AC$((ROUND + 2)) boot probe round $ROUND"
	else
		fail "AC$((ROUND + 2)): boot probe round $ROUND failed (see /tmp/wi01-probe-$ROUND.log)"
	fi
done

# --- AC5: no core changes vs main -------------------------------------------
# Exclusions (owner-approved): the Wi 0.6 botai skeleton (new package + the
# ConfigLoader import/load line). Wi 0.1 itself predates it.
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	"$SERVER/dist/game/data" 2>/dev/null; then
	ok "AC5 no changes in java/ and dist/game/data vs main beyond approved Wi 0.6 scope"
else
	fail "AC5: java/ or dist/game/data modified vs main"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
