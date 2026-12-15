#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.7] soak-1h (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/soak-1h.md
#
# AC1: logs/soak-1h/report.json exists and is structurally valid.
# AC2: credited minutes >= 60, server alive throughout, SEVERE/FATAL == 0.
# AC3: >= 5 of the bots gained >= 1 level (samples first vs last).
# AC4: module.ini is identical to the git version (probe profile restored).
# AC5: artifacts saved (samples.csv, game log) under logs/soak-1h/.
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
REPORT="$ROOT/logs/soak-1h/report.json"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

[ -f "$REPORT" ] || { echo "[FAIL] AC1: $REPORT does not exist"; exit 1; }

RES=$(python3 - "$REPORT" <<'EOF'
import json
import sys

errors = []
with open(sys.argv[1]) as f:
    r = json.load(f)
for field in ("minutes", "bots", "leveledUp", "severeCount", "fatalCount", "serverAliveAtEnd", "stuckEvents"):
    if field not in r:
        errors.append(f"report missing field {field}")
minutes = r.get("minutes", 0)
bots = r.get("bots", 0)
leveled = r.get("leveledUp", -1)
if minutes < 60:
    errors.append(f"credited minutes {minutes} < 60")
if bots < 10:
    errors.append(f"bots {bots} < 10")
if leveled < 5:
    errors.append(f"leveledUp {leveled} < 5 (of {bots})")
if r.get("severeCount", 1) != 0 or r.get("fatalCount", 1) != 0:
    errors.append(f"SEVERE={r.get('severeCount')} FATAL={r.get('fatalCount')} (expected 0/0)")
if r.get("serverAliveAtEnd") is not True:
    errors.append("server was not alive at the end of the credited hour")
for e in errors:
    print("  " + e)
print(f"VALID={'YES' if not errors else 'NO'} MINUTES={minutes} BOTS={bots} LEVELED={leveled}")
sys.exit(1 if errors else 0)
EOF
)
RC=$?
if [ $RC -eq 0 ]; then
	ok "AC1/AC2/AC3 soak report valid ($(echo "$RES" | tail -1))"
else
	fail "AC1/AC2/AC3: $RES"
fi

# --- AC4: module.ini restored -------------------------------------------------
if git -C "$ROOT" diff --quiet -- "$SERVER/dist/game/modules/living-population/config/module.ini" 2>/dev/null; then
	ok "AC4 module.ini identical to git version"
else
	fail "AC4: module.ini differs from git (profile not restored)"
fi

# --- AC5: artifacts -----------------------------------------------------------
for f in "$ROOT/logs/soak-1h/LivingPopulation-samples.csv" "$ROOT/logs/soak-1h/game-stdout.log"; do
	if [ -s "$f" ]; then
		ok "AC5 artifact $(basename "$f")"
	else
		fail "AC5: missing/empty $f"
	fi
done

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
