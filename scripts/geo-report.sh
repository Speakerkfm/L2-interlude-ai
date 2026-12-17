#!/usr/bin/env bash
# Wi 5.6: report the learned geo vs the source anchors + blacklist stats.
set -u
cd "$(dirname "$0")/.." || exit 1
F="L2J_Mobius_CT_0_Interlude github/data/botai/geo-learned.json"
[ -f "$F" ] || { echo "geo-report: no learned store yet ($F)"; exit 0; }
EDGES=$(grep -c '"edge"' "$F")
ARRIVALS=$(grep -c '"arrival"' "$F")
BLOCKED=$(grep '"edge"' "$F" | awk -F'"fails":' '{split($2,a,","); if (a[1]+0>=3) print}' | wc -l | tr -d ' ')
echo "learned edges: $EDGES (blocked-strike>=3: $BLOCKED), arrival samples: $ARRIVALS"
echo "--- top edges by passes:"
grep '"edge"' "$F" | awk -F'"passes":' '{split($2,a,","); split($1,b,"\"edge\":\""); split(b[2],c,"\""); print a[1]+0, c[1]}' | sort -rn | head -10
echo "--- anchors with arrivals (drift candidates):"
grep '"arrival"' "$F" | awk -F'"arrival":"' '{split($2,a,"\""); print a[1]}' | sort | uniq -c | sort -rn | head -10
