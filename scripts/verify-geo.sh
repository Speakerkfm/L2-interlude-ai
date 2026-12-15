#!/usr/bin/env bash
# =============================================================================
# Acceptance test for Wi [PHASE-0.5] geo-probe (ATDD, §0.2 / Прил. G.2).
# Spec: docs/specs/phase-0/geo-probe.md
#
# AC1: data/botai/geo-vetting.json exists and is structurally valid.
# AC2: >= 15 anchors carry real data (verdict ok|blacklist), hours >= 0.5;
#      every §9.1 source is present (data or explicit nodata).
# AC3: parser is reproducible: re-running parse-stuck.py over the saved probe
#      log/samples reproduces the identical file.
# AC4: verdicts follow the threshold (blacklist iff stuckRate > 0.5);
#      rates are consistent with events/(hours*bots).
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
VET="$ROOT/data/botai/geo-vetting.json"
PROBE_LOG_DIR="$ROOT/logs/geo-probe"
FAILURES=0

fail() { echo "[FAIL] $1"; FAILURES=$((FAILURES + 1)); }
ok() { echo "[OK] $1"; }

[ -f "$VET" ] || { echo "[FAIL] AC1: $VET does not exist"; exit 1; }

RES=$(python3 - "$VET" "$ROOT/data/botai/zone-anchors.json" <<'EOF'
import json
import sys
import collections

errors = []
with open(sys.argv[1]) as f:
    vet = json.load(f)
with open(sys.argv[2]) as f:
    anchors = json.load(f)["anchors"]

entries = vet.get("entries", [])
hours = vet.get("hours", 0)
threshold = vet.get("threshold", 0.5)
anchor_ids = {a["id"] for a in anchors}
by_source = collections.defaultdict(set)
for a in anchors:
    by_source[a["source"]].add(a["id"])

seen = set()
data_count = 0
for e in entries:
    for field in ("anchor", "zone", "stuckEvents", "botCount", "stuckRate", "verdict"):
        if field not in e:
            errors.append(f"entry missing field {field}: {e}")
    if e["anchor"] in seen:
        errors.append(f"duplicate anchor {e['anchor']}")
    seen.add(e["anchor"])
    if e["anchor"] not in anchor_ids:
        errors.append(f"unknown anchor {e['anchor']}")
    if e["verdict"] in ("ok", "blacklist"):
        data_count += 1
        if e["botCount"] > 0 and hours > 0:
            expected = e["stuckEvents"] / (hours * e["botCount"])
            if abs(expected - e["stuckRate"]) > 1e-6:
                errors.append(f"rate mismatch {e['anchor']}: {e['stuckRate']} != {expected}")
        want = "blacklist" if e["stuckRate"] > threshold else "ok"
        if e["verdict"] != want:
            errors.append(f"verdict mismatch {e['anchor']}: {e['verdict']} for rate {e['stuckRate']} (threshold {threshold})")
    elif e["verdict"] != "nodata":
        errors.append(f"bad verdict {e['verdict']} for {e['anchor']}")

if data_count < 15:
    errors.append(f"only {data_count} anchors with data (expected >= 15)")
if hours < 0.5:
    errors.append(f"probe hours {hours} < 0.5")

missing_src = [s for s, ids in by_source.items() if not (ids & seen)]
if missing_src:
    errors.append("sources absent from vetting: " + ", ".join(missing_src))

for e in errors:
    print("  " + e)
print(f"VALID={'YES' if not errors else 'NO'} ENTRIES={len(entries)} DATA={data_count} HOURS={hours}")
sys.exit(1 if errors else 0)
EOF
)
RC=$?
if [ $RC -eq 0 ]; then
	ok "AC1/AC2/AC4 geo-vetting valid ($(echo "$RES" | tail -1))"
else
	fail "AC1/AC2/AC4: $RES"
fi

# --- AC3: parser reproducibility -------------------------------------------
if [ -f "$PROBE_LOG_DIR/game-stdout.log" ] && [ -f "$PROBE_LOG_DIR/LivingPopulation-samples.csv" ]; then
	TMP=$(mktemp)
	if python3 "$ROOT/scripts/parse-stuck.py" \
		--log "$PROBE_LOG_DIR/game-stdout.log" \
		--samples "$PROBE_LOG_DIR/LivingPopulation-samples.csv" \
		--anchors "$ROOT/data/botai/zone-anchors.json" \
		--out "$TMP" --quiet >/dev/null 2>&1 && cmp -s "$TMP" "$VET"; then
		ok "AC3 parser reproduces geo-vetting.json byte-identically"
	else
		fail "AC3: parser rerun differs from committed geo-vetting.json"
	fi
	rm -f "$TMP"
else
	fail "AC3: probe log/samples not saved under logs/geo-probe/"
fi

echo "== result: $FAILURES failure(s) =="
exit "$FAILURES"
