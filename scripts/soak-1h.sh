#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-0.7] soak-1h: 10 bots level for one hour on the stand (§15 Фаза 0).
#
# Profile (module.ini, restored after): PopulationSize=10, BirthBatch=10,
# HandoffAllHot=True (observe real leveling without a live player).
# Fresh bot table so the 10 bots are the whole population, born at level 1.
#
# Usage: soak-1h.sh [credited-minutes]     (default 60; +5 min boot allowance)
# Output: logs/soak-1h/{game-stdout.log,LivingPopulation-samples.csv,report.json}
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
MODULE_INI="$SERVER/dist/game/modules/living-population/config/module.ini"
MODULE_CFG="$SERVER/dist/game/modules/living-population/config"
GAME_LOG_DIR="$SERVER/dist/game/log"
CREDITED="${1:-60}"
BOOT_ALLOWANCE=5
OUT="$ROOT/logs/soak-1h"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"

mkdir -p "$OUT"

patch_ini()
{
	python3 - "$MODULE_INI" "$1" "$2" <<'EOF'
import re
import sys
path, key, value = sys.argv[1], sys.argv[2], sys.argv[3]
with open(path) as f:
    text = f.read()
new, n = re.subn(rf"(?m)^{re.escape(key)}\s*=.*$", f"{key} = {value}", text)
if n == 0:
    raise SystemExit(f"key {key} not found in {path}")
with open(path, "w") as f:
    f.write(new)
EOF
}

cp "$MODULE_INI" "$OUT/module.ini.backup"
restore()
{
	cp "$OUT/module.ini.backup" "$MODULE_INI"
}
trap restore EXIT

patch_ini PopulationSize 10
patch_ini BirthBatch 10
patch_ini BirthIntervalMinutes 360
patch_ini HandoffAllHot True
patch_ini PhaseFile "" # natural level-1 births, no phase shortcuts

mysql -uroot l2jmobiusinterlude_dev -e "TRUNCATE TABLE living_population_bots;"

LOG="$OUT/game-stdout.log"
: >"$LOG"
mkdir -p "$SERVER/dist/game/log" "$SERVER/dist/login/log"
(cd "$SERVER/dist/login" && nohup java $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/LoginServer.jar >"$OUT/login-stdout.log" 2>&1 &)

LOGIN_UP=0
for _ in $(seq 1 30); do
	nc -z 127.0.0.1 9014 2>/dev/null && LOGIN_UP=1 && break
	sleep 2
done
[ "$LOGIN_UP" = 1 ] || { echo "soak-1h: login did not open :9014" >&2; exit 1; }

(cd "$SERVER/dist/game" && nohup java $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/GameServer.jar >"$LOG" 2>&1 &)
echo "soak-1h: server starting, waiting for boot..."

game_alive()
{
	pgrep -f "headless.*GameServer\.jar" >/dev/null
}

BOOTED=""
for _ in $(seq 1 120); do
	grep -q "Server loaded in" "$LOG" 2>/dev/null && BOOTED=1 && break
	game_alive || { echo "soak-1h: gameserver died during boot" >&2; tail -20 "$LOG" >&2; exit 1; }
	sleep 5
done
[ -n "$BOOTED" ] || { echo "soak-1h: no readiness marker within 10 minutes" >&2; exit 1; }
echo "soak-1h: booted; ${CREDITED} credited minutes start now."

KILL_AT=$((SECONDS + CREDITED * 60))
ALIVE_END=true
while [ $SECONDS -lt $KILL_AT ]; do
	if ! game_alive; then
		ALIVE_END=false
		echo "soak-1h: gameserver died mid-soak" >&2
		break
	fi
	sleep 30
done

SEVERE=$(grep -c "SEVERE" "$LOG" || true)
FATAL=$(grep -c "FATAL" "$LOG" || true)
STUCK=$(grep -c "Stuck?" "$LOG" || true)

pkill -TERM -f "headless.*GameServer\.jar" 2>/dev/null || true
pkill -TERM -f "headless.*LoginServer\.jar" 2>/dev/null || true
sleep 8
pkill -KILL -f "headless.*GameServer\.jar" 2>/dev/null || true
pkill -KILL -f "headless.*LoginServer\.jar" 2>/dev/null || true

[ -f "$GAME_LOG_DIR/LivingPopulation-samples.csv" ] && cp "$GAME_LOG_DIR/LivingPopulation-samples.csv" "$OUT/" || echo "soak-1h: note: samples not written"

python3 - "$OUT/LivingPopulation-samples.csv" "$OUT/report.json" "$CREDITED" "$SEVERE" "$FATAL" "$STUCK" "$ALIVE_END" <<'EOF'
import json
import sys
from collections import defaultdict

samples, out, minutes, severe, fatal, stuck, alive = sys.argv[1:8]
levels = defaultdict(list)  # name -> [(t, level)]
try:
    with open(samples, encoding="utf-8", errors="replace") as f:
        header = None
        for line in f:
            if line.startswith("t,sim,id"):
                header = line.rstrip("\n").split(",")
                idx = {n: i for i, n in enumerate(header)}
                break
        if header:
            for line in f:
                parts = line.rstrip("\n").split(",")
                if len(parts) < len(header):
                    continue
                try:
                    levels[parts[idx["name"]]].append((int(parts[idx["t"]]), int(parts[idx["level"]])))
                except ValueError:
                    continue
except FileNotFoundError:
    pass

bots = len(levels)
leveled = sum(1 for rows in levels.values() if rows and max(l for _, l in rows) > min(l for _, l in rows))
report = {
    "minutes": int(minutes),
    "bots": bots,
    "leveledUp": leveled,
    "severeCount": int(severe),
    "fatalCount": int(fatal),
    "stuckEvents": int(stuck),
    "serverAliveAtEnd": alive == "true",
}
with open(out, "w") as f:
    json.dump(report, f, indent=2)
    f.write("\n")
print(f"soak-1h: report -> {out}: {json.dumps(report)}")
EOF
