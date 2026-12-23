#!/usr/bin/env bash
# =============================================================================
# PMD ratchet for botai and livingpop (stage 1 of the 2026-12-22 quality plan;
# livingpop joined 2026-12-24 by the owner's decision: the same quality
# requirements apply where the status race lives).
#
# Runs PMD 7 with quality/pmd-botai.xml over java/com/livingworlds/botai and
# java/org/l2jmobius/gameserver/livingpop, and compares the per-rule counts
# with quality/baseline.json and quality/baseline-livingpop.json: every count
# (and the summed value of the complexity rules) may only go DOWN. New rules
# firing is a failure. To re-baseline after a real cleanup:
# scripts/quality-check.sh --update-baseline - and only ever downward.
#
# Needs scripts/quality-setup.sh once (PMD) and scripts/dev-build.sh once
# (build/bin engine classes form PMD's aux-classpath, so findings are stable
# across the dev Mac and CI).
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
Q="$SERVER/build/quality"
REPO_BUILD="$ROOT/build"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"

UPDATE=""
if [ "${1:-}" = "--update-baseline" ]; then
	UPDATE="--update"
elif [ -n "${1:-}" ]; then
	echo "usage: $0 [--update-baseline]" >&2
	exit 2
fi

PMD_BIN="$(ls "$Q"/pmd-bin-*/bin/pmd 2>/dev/null | head -1 || true)"
if [ -z "$PMD_BIN" ]; then
	echo "quality-check: PMD not installed - run scripts/quality-setup.sh first." >&2
	exit 2
fi
if [ ! -d "$REPO_BUILD/bin" ]; then
	echo "quality-check: $REPO_BUILD/bin is missing (engine classes for the aux classpath) - run scripts/dev-build.sh first." >&2
	exit 2
fi
PMD_VERSION="$(basename "$(dirname "$(dirname "$PMD_BIN")")" | sed 's/^pmd-bin-//')"

AUX="$(ls "$SERVER"/dist/libs/*.jar 2>/dev/null | grep -v -- '-sources\.jar$' | paste -sd: -):$REPO_BUILD/bin"
OUT="$SERVER/build/quality-report"
mkdir -p "$OUT"

echo ">>> PMD $PMD_VERSION over java/com/livingworlds/botai (ruleset: quality/pmd-botai.xml)"
set +e
"$PMD_BIN" check \
	--dir "$SERVER/java/com/livingworlds/botai" \
	--rulesets "$ROOT/quality/pmd-botai.xml" \
	--aux-classpath "$AUX" \
	--format csv \
	--report-file "$OUT/pmd-botai.csv" \
	--no-cache --no-progress > "$OUT/pmd.log" 2>&1
RC=$?
set -e
# PMD exits 4 when it found violations (expected) and 0 when clean; anything else is a tool failure.
if [ "$RC" != "0" ] && [ "$RC" != "4" ]; then
	echo "quality-check: PMD itself failed (rc=$RC):" >&2
	tail -5 "$OUT/pmd.log" >&2
	exit 2
fi

python3 "$ROOT/quality/pmd_ratchet.py" \
	--csv "$OUT/pmd-botai.csv" \
	--baseline "$ROOT/quality/baseline.json" \
	--commit "$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)" \
	--pmd-version "$PMD_VERSION" \
	$UPDATE

echo ">>> PMD $PMD_VERSION over java/org/l2jmobius/gameserver/livingpop (ruleset: quality/pmd-botai.xml)"
set +e
"$PMD_BIN" check \
	--dir "$SERVER/java/org/l2jmobius/gameserver/livingpop" \
	--rulesets "$ROOT/quality/pmd-botai.xml" \
	--aux-classpath "$AUX" \
	--format csv \
	--report-file "$OUT/pmd-livingpop.csv" \
	--no-cache --no-progress > "$OUT/pmd-livingpop.log" 2>&1
RC=$?
set -e
if [ "$RC" != "0" ] && [ "$RC" != "4" ]; then
	echo "quality-check: PMD itself failed over livingpop (rc=$RC):" >&2
	tail -5 "$OUT/pmd-livingpop.log" >&2
	exit 2
fi

python3 "$ROOT/quality/pmd_ratchet.py" \
	--csv "$OUT/pmd-livingpop.csv" \
	--baseline "$ROOT/quality/baseline-livingpop.json" \
	--commit "$(git -C "$ROOT" rev-parse --short HEAD 2>/dev/null || echo unknown)" \
	--pmd-version "$PMD_VERSION" \
	$UPDATE
