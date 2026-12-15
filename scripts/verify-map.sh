#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.2] map-bot-core (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/map-bot-core.md
#
# AC1: every code file (.java/.xml) mentioned in docs/codebase-map.md
#      resolves to a real file in the repo tree (full/relative paths and bare
#      class names). Data/config file names are not asserted (runtime
#      artifacts and future BotAi files are legitimately referenced).
# AC2: the map contains all 9+ audit sections + binding-table anchors +
#      §3.4 extension points (spawn, AI task, death/kill, clan, chat, config).
# AC4: nothing outside docs/, scripts/, agent-journal.md changed vs main
#      (except the owner-approved Wi 0.1 stand switch of Database.ini).
# (AC3 — per-mechanic verdicts — is owner review, not automatable.)
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
GAMESSRC="$SERVER/java/org/l2jmobius/gameserver"
MAP="$ROOT/docs/codebase-map.md"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

[ -f "$MAP" ] || { echo "[FAIL] AC1/AC2: $MAP does not exist"; exit 1; }

# --- AC1: mentioned code files exist ----------------------------------------
MISSING=0
COUNT=0
while IFS= read -r tok; do
	COUNT=$((COUNT + 1))
	case "$tok" in
	*/*)
		if [ -f "$ROOT/$tok" ] || [ -f "$SERVER/$tok" ] || [ -f "$GAMESSRC/$tok" ]; then :; else
			echo "  [missing] $tok"; MISSING=$((MISSING + 1))
		fi
		;;
	*)
		HITS=$(find "$SERVER/java" -name "$tok" -not -path "*/build/*" 2>/dev/null | head -1)
		if [ -n "$HITS" ]; then :; else
			echo "  [missing] $tok"; MISSING=$((MISSING + 1))
		fi
		;;
	esac
done < <(grep -oE '[A-Za-z0-9_./-]+\.(java|xml)' "$MAP" | sort -u)
if [ "$MISSING" -eq 0 ]; then ok "AC1 all $COUNT mentioned code files exist"; else fail "AC1: $MISSING/$COUNT mentioned code files not found"; fi

# --- AC2: structure ---------------------------------------------------------
SECTION=$(grep -cE '^## [0-9]+\. ' "$MAP")
if [ "$SECTION" -ge 9 ] 2>/dev/null; then ok "AC2 audit sections ($SECTION/9+)"; else fail "AC2: $SECTION/9 numbered audit sections"; fi

for anchor in "Связывание" "BehaviorKernel" "FakePlayer Core" "WorldEventBus"; do
	grep -q "$anchor" "$MAP" || fail "AC2: binding table anchor '$anchor' missing"
done
ok "AC2 binding table anchors present"

# --- Wi 0.3 additions (map-llm-persist) --------------------------------------
WI03_MISSING=0
for anchor3 in "127.0.0.1:5000" "memory.json" "ровайдер" "ХикариCP\|DatabaseFactory\|ConnectionFactory" "run_all\|tests/run"; do
	grep -q "$anchor3" "$MAP" || { fail "Wi0.3 AC2: anchor '$anchor3' missing from map"; WI03_MISSING=1; }
done
[ "$WI03_MISSING" -eq 0 ] && ok "Wi0.3 AC2 llm/persist/tests anchors present"
SECTION3=$(grep -cE '^## 1[1-9]\. ' "$MAP")
if [ "$SECTION3" -ge 4 ] 2>/dev/null; then ok "Wi0.3 AC2 extended sections ($SECTION3/4+)"; else fail "Wi0.3 AC2: $SECTION3/4 extended sections (## 11..14)"; fi

for ep in "спавн" "AI-таск|AI таск|ai-таск" "doDie|onDeath" "killer|ON_PLAYER_PVP_KILL" "клана|Clan" "чат|Chat" "конфиг|Config"; do
	grep -qiE "$ep" "$MAP" || fail "AC2: extension point '$ep' not covered"
done
ok "AC2 extension points covered"

# --- AC4: change scope ------------------------------------------------------
# Exclusions (owner-approved, documented): the Wi 0.1 stand switch of the two
# Database.ini files (config, not audit scope) and the Wi 0.6 botai skeleton
# (new package + the ConfigLoader import/load line) — nothing else may differ
# from main under java/ or dist/game/data.
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" \
	"$SERVER/dist/game/data" 2>/dev/null; then
	ok "AC4 no code/data changes vs main beyond approved Wi 0.1/0.6 scope"
else
	fail "AC4: unexpected code/data changes vs main"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
