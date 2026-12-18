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
MEASURE_INI="$SERVER/dist/game/modules/living-measure/config/module.ini"
BOTAI_INI="$SERVER/dist/game/config/Custom/BotAi.ini"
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
	# probe-phase.txt is a tracked file in the working tree — restore its
	# CONTENT, don't delete it (incident: rm left the tree dirty).
	cp "$ROOT/data/botai/probe-phase.txt" "$MODULE_CFG/probe-phase.txt"
}
trap restore EXIT

patch_ini PopulationSize 66
patch_ini BirthBatch 66
patch_ini BirthIntervalMinutes 360
patch_ini PhaseFile probe-phase.txt
cp "$ROOT/data/botai/probe-phase.txt" "$MODULE_CFG/probe-phase.txt"
# Phase-0 correction (Wi 1.1): HandoffAllHot needs a live player online — the
# headless stand materializes bots through the build's own living-measure
# module instead, so the probe finally sees REAL hot movement.
MEASURE_BAK="$OUT/measure.ini.backup"
cp "$MEASURE_INI" "$MEASURE_BAK"
BOTAI_BAK="$OUT/BotAi.ini.backup"
cp "$BOTAI_INI" "$BOTAI_BAK"
restore_measure() { cp "$MEASURE_BAK" "$MEASURE_INI"; cp "$BOTAI_BAK" "$BOTAI_INI"; }
trap 'restore_measure; restore' EXIT
mpatch() { sed -i '' -E "s/^$1[[:space:]]*=.*/$1 = $2/" "$MEASURE_INI"; }
mpatch Enabled True
mpatch Mode hot
mpatch Bots 66
mpatch Minutes "$PROBE_MINUTES"
mpatch ShutdownWhenDone False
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
echo "geo-probe: server starting, waiting for boot (hot materialization can be silent for minutes)..."

game_alive()
{
	# The JVM process itself: pgrep sees real processes ($! from the
	# nohup-intercepting harness is virtual and lies). Log silence is NOT
	# death — materializing 66 hot bots boots silently for minutes.
	pgrep -f "headless.*GameServer\.jar" >/dev/null
}

# Boot wait: readiness marker (up to 10 min — hot materialization is slow).
BOOTED=""
for _ in $(seq 1 120); do
	if grep -q "Server loaded in" "$LOG" 2>/dev/null; then
		BOOTED=1
		break
	fi
	if ! game_alive; then
		echo "geo-probe: gameserver died during boot" >&2
		tail -20 "$LOG" >&2
		exit 1
	fi
	sleep 5
done
if [ -z "$BOOTED" ]; then
	echo "geo-probe: no readiness marker within 10 minutes" >&2
	exit 1
fi
echo "geo-probe: booted; ${PROBE_MINUTES} minutes of probe time start now."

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
