#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-0.5] geo-probe: run the stand with a hot probe population and
# collect stuck events for zone vetting (TDD Прил. F.2).
#
# Profile (module.ini, restored after): PopulationSize=66, HandoffAllHot=True,
# PhaseFile=probe-phase.txt (bands over all tiers), BirthBatch=66 (one wave).
# The dev bot table is wiped so the phase bands apply to a fresh population.
#
# Usage: geo-probe.sh [minutes]        (default 45)
# Output: logs/geo-probe/{game-stdout.log,LivingPopulation-samples.csv,
#                         module.ini.used}
# Then:   python3 scripts/parse-stuck.py ...   -> data/botai/geo-vetting.json
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
MODULE_INI="$SERVER/dist/game/modules/living-population/config/module.ini"
MODULE_CFG="$SERVER/dist/game/modules/living-population/config"
GAME_LOG_DIR="$SERVER/dist/game/log"
PROBE_MINUTES="${1:-45}"
OUT="$ROOT/logs/geo-probe"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"

mkdir -p "$OUT"

# --- 1. probe profile (backup + patch module.ini) ---------------------------
BACKUP="$OUT/module.ini.backup"
cp "$MODULE_INI" "$BACKUP"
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
restore()
{
	cp "$BACKUP" "$MODULE_INI"
	rm -f "$MODULE_CFG/probe-phase.txt"
}
trap restore EXIT

patch_ini PopulationSize 66
patch_ini HandoffAllHot True
patch_ini BirthBatch 66
patch_ini BirthIntervalMinutes 360
patch_ini PhaseFile probe-phase.txt
cp "$ROOT/data/botai/probe-phase.txt" "$MODULE_CFG/probe-phase.txt"
cp "$MODULE_INI" "$OUT/module.ini.used"

# --- 2. fresh population in the dev schema ----------------------------------
mysql -uroot l2jmobiusinterlude_dev -e "TRUNCATE TABLE living_population_bots;"

# --- 3. run the server for PROBE_MINUTES ------------------------------------
LOG="$OUT/game-stdout.log"
: >"$LOG"
mkdir -p "$SERVER/dist/game/log" "$SERVER/dist/login/log"
(cd "$SERVER/dist/login" && nohup java $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/LoginServer.jar >"$OUT/login-stdout.log" 2>&1 & echo $! >"$OUT/login.pid")

LOGIN_UP=0
for _ in $(seq 1 30); do
	nc -z 127.0.0.1 9014 2>/dev/null && LOGIN_UP=1 && break
	sleep 2
done
[ "$LOGIN_UP" = 1 ] || { echo "geo-probe: login did not open :9014" >&2; exit 1; }

(cd "$SERVER/dist/game" && nohup java $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/GameServer.jar >"$LOG" 2>&1 & echo $! >"$OUT/game.pid")
echo "geo-probe: server up, running for ${PROBE_MINUTES} minutes..."

game_alive()
{
	# LivingPopulation writes log lines at least every minute; virtual pids
	# from the nohup-intercepting harness cannot be trusted for kill -0.
	[ -n "$(find "$LOG" -mmin -3 2>/dev/null)" ]
}

sleep 60 # let it boot fully before counting probe time
KILL_AT=$((SECONDS + PROBE_MINUTES * 60))
while [ $SECONDS -lt $KILL_AT ]; do
	if ! game_alive; then
		echo "geo-probe: gameserver died mid-probe" >&2
		break
	fi
	sleep 30
done

pkill -TERM -f "headless.*GameServer\.jar" 2>/dev/null || true
pkill -TERM -f "headless.*LoginServer\.jar" 2>/dev/null || true
sleep 8
pkill -KILL -f "headless.*GameServer\.jar" 2>/dev/null || true
pkill -KILL -f "headless.*LoginServer\.jar" 2>/dev/null || true

# --- 4. collect artifacts -----------------------------------------------------
for f in LivingPopulation-samples.csv LivingPopulation-decisions.jsonl; do
	[ -f "$GAME_LOG_DIR/$f" ] && cp "$GAME_LOG_DIR/$f" "$OUT/" || echo "geo-probe: note: $f not written"
done
echo "geo-probe: done. Stuck lines: $(grep -c 'Stuck?' "$LOG" || true); artifacts in $OUT"
