#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.2] map-bot-core (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/map-bot-core.md
#
# AC1: every .java/.xml/.properties/.py file path mentioned in
#      docs/codebase-map.md resolves to a real file in the repo tree.
# AC2: the map contains all 9 audit sections + the TDD→code binding table +
#      all §3.4 extension points named (spawn, AI task, onDeath/onKill,
#      clan events, chat, configs).
# AC4: nothing outside docs/, scripts/, agent-journal.md changed vs main.
# (AC3 — per-mechanic verdicts — is owner review, not automatable.)
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
MAP="$ROOT/docs/codebase-map.md"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

[ -f "$MAP" ] || { echo "[FAIL] AC1/AC2: $MAP does not exist"; exit 1; }

# --- AC1: mentioned files exist --------------------------------------------
MISSING=0
COUNT=0
while IFS= read -r tok; do
	COUNT=$((COUNT + 1))
	case "$tok" in
	*/*)
		[ -f "$ROOT/$tok" ] || [ -f "$SERVER/$tok" ] || { echo "  [missing] $tok"; MISSING=$((MISSING + 1)); }
		;;
	*)
		HITS=$(find "$SERVER" -name "$tok" -not -path "*/build/*" 2>/dev/null | head -1)
		[ -n "$HITS" ] || { echo "  [missing] $tok"; MISSING=$((MISSING + 1)); }
		;;
	esac
done < <(grep -oE '[A-Za-z0-9_./-]+\.(java|xml|properties|py|ini|json|txt)' "$MAP" | sort -u)
if [ "$MISSING" -eq 0 ]; then ok "AC1 all $COUNT mentioned files exist"; else fail "AC1: $MISSING/$COUNT mentioned files not found"; fi

# --- AC2: structure ---------------------------------------------------------
SECTION=0
while IFS= read -r h; do
	SECTION=$((SECTION + 1))
done < <(grep -cE '^## [0-9]+\. ' "$MAP")
[ "$SECTION" -ge 9 ] || fail "AC2: $SECTION/9 numbered audit sections"
[ "$SECTION" -ge 9 ] && ok "AC2 audit sections ($SECTION/9)"

for anchor in "Связывание" "BehaviorKernel" "FakePlayer Core" "WorldEventBus"; do
	grep -q "$anchor" "$MAP" || fail "AC2: binding table anchor '$anchor' missing"
done
ok "AC2 binding table anchors present"

for ep in "спавн" "AI-таск\|AI таск\|ai-таск" "onDeath\|doDie" "onKill\|killer" "клана" "чат" "конфиг"; do
	grep -qiE "$ep" "$MAP" || fail "AC2: extension point '$ep' not covered"
done
ok "AC2 extension points covered"

# --- AC4: change scope ------------------------------------------------------
if git -C "$ROOT" diff --quiet main -- "$SERVER/java" "$SERVER/dist/game/data" "$SERVER/dist/game/config" 2>/dev/null; then
	ok "AC4 no code/config changes vs main"
else
	fail "AC4: changes outside docs/scripts/journal vs main"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
