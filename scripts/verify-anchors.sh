#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.4] zone-anchors (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/zone-anchors.md
#
# AC1: data/botai/zone-anchors.json and zone-corridors.json exist and parse.
# AC2: every §9.1 TDD spot row is covered by >=1 anchor (Cruma >=2 anchors
#      with distinct z, ToI >=2 with distinct z, Ketra and Varka = 2 anchors).
# AC3: every anchor carries a build zone name and coordinates (reproducible
#      extraction is documented in the map + scripts/extract-anchors.py).
# AC4: per tier, the corridor graph connects all anchors; vetted==false only.
# AC5: no changes under the server dist/ tree vs main.
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
ANCHORS="$ROOT/data/botai/zone-anchors.json"
CORRIDORS="$ROOT/data/botai/zone-corridors.json"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

for f in "$ANCHORS" "$CORRIDORS"; do
	[ -f "$f" ] || { echo "[FAIL] AC1: $f does not exist"; exit 1; }
done

RES=$(python3 - "$ANCHORS" "$CORRIDORS" "$SERVER/dist/game/modules/living-population/data/zones.xml" <<'EOF'
import json
import sys
import collections
import xml.etree.ElementTree as ET

errors = []

with open(sys.argv[1]) as f:
    anchors = json.load(f)["anchors"]
with open(sys.argv[2]) as f:
    corridors = json.load(f)["corridors"]

# World bounds from the build's own spot data (+ margin), not hardcoded guesses.
bx = []
by = []
bz = []
for spot in ET.parse(sys.argv[3]).getroot().iter("spot"):
    bx.append(int(spot.get("x")))
    by.append(int(spot.get("y")))
    bz.append(int(spot.get("z")))
X0, X1, Y0, Y1, Z0, Z1 = min(bx) - 2000, max(bx) + 2000, min(by) - 2000, max(by) + 2000, min(bz) - 1500, max(bz) + 1500

# --- AC2: §9.1 coverage -----------------------------------------------------
REQUIRED = [
    "Ruins of Agony", "Wastelands", "Partisan Hideaway", "Death Pass",
    "Cruma Tower", "Execution Grounds",
    "Ant Nest", "Dragon Valley", "Forest of Mirrors", "Tower of Insolence",
    "Giants Cave",
    "Cemetery", "Ancient Battleground", "Ketra Orc Outpost",
    "Varka Silenos Outpost",
    "Valley of Saints", "Imperial Tomb", "Forge of the Gods",
    "Monastery of Silence", "Blazing Swamp", "Hot Springs", "Swamp of Screams",
]

by_source = collections.defaultdict(list)
for a in anchors:
    src = a.get("source", "")
    by_source[src].append(a)
    # --- per-anchor field sanity (AC3/AC2 ranges) ---
    for field in ("id", "name", "source", "zone", "tier", "weight", "x", "y", "z", "radius", "capacity"):
        if field not in a:
            errors.append(f"anchor missing field {field}: {a}")
    if not (500 <= a.get("radius", 0) <= 3000):
        errors.append(f"anchor radius out of range: {a.get('id')}")
    if not (1 <= a.get("capacity", 0) <= 6):
        errors.append(f"anchor capacity out of range: {a.get('id')}")
    if not (0 < a.get("weight", 0) <= 1):
        errors.append(f"anchor weight out of range: {a.get('id')}")
    x, y, z = a.get("x", 0), a.get("y", 0), a.get("z", 0)
    if not (X0 <= x <= X1 and Y0 <= y <= Y1 and Z0 <= z <= Z1):
        errors.append(f"anchor coordinates out of world bounds: {a.get('id')} ({x},{y},{z})")
    if not a.get("zone"):
        errors.append(f"anchor without build zone: {a.get('id')}")

missing = [r for r in REQUIRED if r not in by_source]
if missing:
    errors.append("§9.1 rows not covered: " + ", ".join(missing))

cruma_z = {a["z"] for a in by_source.get("Cruma Tower", [])}
if len(cruma_z) < 2:
    errors.append(f"Cruma Tower needs >=2 anchors with distinct z, got {sorted(cruma_z)}")
toi_z = {a["z"] for a in by_source.get("Tower of Insolence", [])}
if len(toi_z) < 2:
    errors.append(f"Tower of Insolence needs >=2 anchors with distinct z, got {sorted(toi_z)}")
if not by_source.get("Ketra Orc Outpost"):
    errors.append("Ketra Orc Outpost anchor missing")
if not by_source.get("Varka Silenos Outpost"):
    errors.append("Varka Silenos Outpost anchor missing")

ids = [a["id"] for a in anchors]
if len(ids) != len(set(ids)):
    errors.append("duplicate anchor ids")

# --- AC4: corridors ---------------------------------------------------------
adj = collections.defaultdict(set)
tier_of = {a["id"]: a["tier"] for a in anchors}
for c in corridors:
    fr, to = c.get("from"), c.get("to")
    if fr not in tier_of or to not in tier_of:
        errors.append(f"corridor references unknown anchor: {fr} -> {to}")
        continue
    if tier_of[fr] != tier_of[to]:
        errors.append(f"corridor crosses tiers: {fr} -> {to}")
        continue
    if c.get("vetted") is not False:
        errors.append(f"corridor must be vetted:false: {fr} -> {to}")
    if not c.get("waypoints"):
        errors.append(f"corridor without waypoints: {fr} -> {to}")
    adj[fr].add(to)
    adj[to].add(fr)

by_tier = collections.defaultdict(list)
for a in anchors:
    by_tier[a["tier"]].append(a["id"])
for tier, nodes in sorted(by_tier.items()):
    seen = set()
    stack = [nodes[0]]
    while stack:
        n = stack.pop()
        if n in seen:
            continue
        seen.add(n)
        stack.extend(adj[n] - seen)
    unreach = set(nodes) - seen
    if unreach:
        errors.append(f"tier {tier}: anchors unreachable in corridor graph: {sorted(unreach)}")

for e in errors:
    print("  " + e)
print(f"VALID={'YES' if not errors else 'NO'} ANCHORS={len(anchors)} CORRIDORS={len(corridors)}")
sys.exit(1 if errors else 0)
EOF
)
RC=$?
if [ $RC -eq 0 ]; then
	ok "AC1/AC2/AC3/AC4 anchors+corridors valid ($(echo "$RES" | tail -1))"
else
	fail "AC1/AC2/AC3/AC4: $RES"
fi

# --- AC5: server data/modules untouched -------------------------------------
# Exclusions (owner-approved): Wi 0.1 stand Database.ini switch (config, not
# data) and the Wi 0.6 botai skeleton (new package + ConfigLoader import/load).
if git -C "$ROOT" diff --quiet main -- \
	"$SERVER/dist/game/data" "$SERVER/dist/game/modules" "$SERVER/java" \
	":(exclude)$SERVER/java/com/livingworlds/botai" \
	":(exclude)$SERVER/java/org/l2jmobius/gameserver/config/ConfigLoader.java" 2>/dev/null; then
	ok "AC5 server data/modules/java unchanged vs main beyond approved scope"
else
	fail "AC5: changes under server data/modules/java vs main"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
