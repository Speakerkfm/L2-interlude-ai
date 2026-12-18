#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-1.1] kernel-soak: run the stand with the BotAi kernel enabled over
# a hot population and leave BotAi-ticks.txt behind for scripts/verify-kernel.sh.
#
# Profile (restored after): module.ini PopulationSize/BirthBatch/HandoffAllHot/
# PhaseFile + Custom/BotAi.ini botAiEnabled=True.
#
# Usage: kernel-soak.sh [minutes]        (default 30)
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
MODULE_INI="$SERVER/dist/game/modules/living-population/config/module.ini"
MEASURE_INI="$SERVER/dist/game/modules/living-measure/config/module.ini"
BOTAI_INI="$SERVER/dist/game/config/Custom/BotAi.ini"
MINUTES="${1:-30}"
OUT="$ROOT/logs/kernel-soak"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"

mkdir -p "$OUT"

patch_ini()
{
	python3 - "$1" "$2" "$3" <<'EOF'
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
cp "$MEASURE_INI" "$OUT/measure.ini.backup"
cp "$BOTAI_INI" "$OUT/BotAi.ini.backup"
restore()
{
	# HEAD baseline, not backups: a soak that starts on a dirty ini must not
	# launder that dirt through its own backup (lesson: backup-inheritance).
	git -C "$SERVER" show "HEAD:./dist/game/config/Custom/BotAi.ini" > "$BOTAI_INI"
	git -C "$SERVER" show "HEAD:./dist/game/modules/living-population/config/module.ini" > "$MODULE_INI"
	git -C "$SERVER" show "HEAD:./dist/game/modules/living-measure/config/module.ini" > "$MEASURE_INI"
}

baseline_from_head()
{
	git -C "$SERVER" show "HEAD:./dist/game/config/Custom/BotAi.ini" > "$BOTAI_INI"
	git -C "$SERVER" show "HEAD:./dist/game/modules/living-population/config/module.ini" > "$MODULE_INI"
	git -C "$SERVER" show "HEAD:./dist/game/modules/living-measure/config/module.ini" > "$MEASURE_INI"
}
trap restore EXIT

# PopulationSize must cover the full seed too: the module only manages (and
# lets living-measure hot) at most PopulationSize bots — 474 seeds under a
# 100 cap left 372 rows inert ("cold bots" on the owner's screen).
# Owner decision (2026-12-18): cold ceiling 1000, hot ceiling 500 — the
# 474 mature seed stays the PvP core; the engine births ~526 organic cold
# rows up to the cap; living-measure may hot up to 500.
baseline_from_head
patch_ini "$MODULE_INI" PopulationSize "${COLD_BOTS:-1000}"
patch_ini "$MODULE_INI" BirthBatch "${COLD_BOTS:-1000}"
patch_ini "$MODULE_INI" HandoffMaxHotBots "${HOT_BOTS:-500}"
patch_ini "$MODULE_INI" BirthIntervalMinutes 360
patch_ini "$MODULE_INI" PhaseFile ""
# Wi 4.5 stand: batch 500 (my speed patch) flips the whole seeded population
# to town-shopping in the resolver's FIRST 30s tick, before measure can draft
# hunters — 128 gives the draft a ~2-minute window (hot bots are exempt).
patch_ini "$MODULE_INI" ColdResolveBatch 128
patch_ini "$BOTAI_INI" botAiEnabled True
# Wi 2.9b owner-facing observability + stand keep-warm (roster bleed fix).
patch_ini "$BOTAI_INI" combatJournal True
patch_ini "$BOTAI_INI" standKeepWarm True
# Wi 4.3: engine keeps grand bosses dormant at boot — spawn them for epic hunts
patch_ini "$BOTAI_INI" epicStandSpawn True
# Wi 5.8 stand lever: cold->hot triggers on (KPI starvation wakes cold bots)
if [ "${HOT_TRIGGERS:-0}" = "1" ]; then
	patch_ini "$BOTAI_INI" hotTriggersEnabled True
fi

# Wi 5.1 stand lever: director cycle squeezed to 5 min so a 20-min window
# sees status lines and the jsonl (30-min default fits only long soaks)
if [ "${DIRECTOR_STAND:-0}" = "1" ]; then
	patch_ini "$BOTAI_INI" director.cycleMinutes 5
fi

# Wi 4.4 stand lever: patrol rolls at 6/h so a 15-min window sees starts
if [ "${PK_STAND:-0}" = "1" ]; then
	patch_ini "$BOTAI_INI" pkHuntPerPartyPerHour 6.0
fi
# Wi 4.5 stand levers: primed engine war + 1-min muster grace
if [ "${MASS_STAND:-0}" = "1" ]; then
	patch_ini "$BOTAI_INI" massStandPrime True
	patch_ini "$BOTAI_INI" mercStandPrime True
	patch_ini "$BOTAI_INI" assemblyGraceMin 1
fi
if [ "${WINDOWS_STAND:-0}" = "1" ]; then
	# Wi 4.8 A/B: a 2-hour prime window that deliberately excludes the
	# current hour — the mass gate must block and say so
	H=$(date +%H)
	patch_ini "$BOTAI_INI" activityWindows True
	patch_ini "$BOTAI_INI" primeTimeStart "$(( (H + 2) % 24 ))"
	patch_ini "$BOTAI_INI" primeTimeEnd "$(( (H + 3) % 24 ))"
fi
# Wi 3.4: council with the real LLM (key arrives via the environment only).
if [ "${LLM_RUN:-0}" = "1" ]; then
	patch_ini "$BOTAI_INI" llmEnabled True
	# Stand realism: the §7.2 threshold (40) assumes days of organic grudges;
	# killer objectIds are rematerialized each boot, so a minutes-long window
	# cannot reach it. Two kills light the real pipeline (guardrails intact).
	patch_ini "$BOTAI_INI" warDeclareThreshold 0
fi
# Wi 3.4: engine-clan membership for materialized bots (in-memory, stand-only).
patch_ini "$BOTAI_INI" standClans True
# A dying zombie's trap-restore can land AFTER this patch and silently flip
# the flag back (18:44 race) — verify the patch actually stuck before booting.
if ! grep -q "^botAiEnabled = True$" "$BOTAI_INI"; then
	echo "kernel-soak: botAiEnabled patch did not stick (trap race?) — aborting" >&2
	exit 1
fi
# SELFTEST=1 additionally enables the dev-only FSM stimulus injector (Wi 1.2).
[ "${SELFTEST:-0}" = "1" ] && patch_ini "$BOTAI_INI" botAiSelfTest True
# ASSIST=1 enables the dev-only assist-protocol pipeline smoke (Wi 1.4).
[ "${ASSIST:-0}" = "1" ] && patch_ini "$BOTAI_INI" botAiAssistSelfTest True
# AMBUSH_THRESHOLD: override the §9.7 coin for smoke evidence (Wi 2.5).
[ -n "${AMBUSH_THRESHOLD:-}" ] && patch_ini "$BOTAI_INI" ambushAggressionThreshold "$AMBUSH_THRESHOLD"
# Headless stand has no live player, and HandoffAllHot only works "while you
# are online": the build's own test module living-measure forces bots hot
# via manager.setBotHot (the .livingpop hot GM path) — same as run_measure.sh.
patch_ini "$MEASURE_INI" Enabled True
patch_ini "$MEASURE_INI" Mode hot
# Owner decision (2026-12-16 "расширим охват"): the whole seeded population
# goes hot, not just the lowest 100 ids — encounter density across ALL anchors.
patch_ini "$MEASURE_INI" Bots "${HOT_BOTS:-500}"
patch_ini "$MEASURE_INI" Minutes "$MINUTES"
patch_ini "$MEASURE_INI" ShutdownWhenDone False
echo "kernel-soak: measure ini now: $(grep -E '^(Mode|Bots|Minutes|ShutdownWhenDone)' "$MEASURE_INI" | tr '\n' ' ')"

rm -f "$SERVER/dist/game/log/BotAi-ticks.txt"
mysql -uroot l2jmobiusinterlude_dev -e "TRUNCATE TABLE living_population_bots;"

# SEED_MATURE=1: seed AFTER the truncate but BEFORE boot — the module
# preserves existing rows and only tops the population up to its target;
# post-boot updates get overwritten by its first cold-sim persist.
if [ "${SEED_MATURE:-0}" = "1" ]; then
	python3 "$ROOT/scripts/seed-mature-bots.py" "${SEED_PER_ANCHOR:-6}"
	echo "kernel-soak: mature bots seeded at anchors"
fi

LOG="$OUT/game-stdout.log"
: >"$LOG"
mkdir -p "$SERVER/dist/game/log" "$SERVER/dist/login/log"
(cd "$SERVER/dist/login" && nohup java $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/LoginServer.jar >"$OUT/login-stdout.log" 2>&1 &)

LOGIN_UP=0
for _ in $(seq 1 30); do
	nc -z 127.0.0.1 9014 2>/dev/null && LOGIN_UP=1 && break
	sleep 2
done
[ "$LOGIN_UP" = 1 ] || { echo "kernel-soak: login did not open :9014" >&2; exit 1; }

(cd "$SERVER/dist/game" && nohup java $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/GameServer.jar >"$LOG" 2>&1 &)
echo "kernel-soak: server starting, waiting for boot..."

game_alive()
{
	pgrep -f "headless.*GameServer\.jar" >/dev/null
}

BOOTED=""
for _ in $(seq 1 120); do
	grep -q "Server loaded in" "$LOG" 2>/dev/null && BOOTED=1 && break
	# Grace: the nohup subshell may not have exec'd java yet when the first
	# iterations run (fork latency under load) — a premature liveness check
	# declared "died during boot" and the exit-trap restored the ini to False
	# before java had read it (three mystery BotAi-off boots).
	if [ "$_" -gt 2 ] && ! game_alive; then
		echo "kernel-soak: gameserver died during boot" >&2
		tail -20 "$LOG" >&2
		exit 1
	fi
	sleep 5
done
[ -n "$BOOTED" ] || { echo "kernel-soak: no readiness marker within 10 minutes" >&2; exit 1; }
grep -q "BotAi: enabled" "$LOG" || { echo "kernel-soak: BotAi did not enable (check Custom/BotAi.ini)" >&2; exit 1; }
echo "kernel-soak: booted with BotAi; ${MINUTES} minutes start now."

KILL_AT=$((SECONDS + MINUTES * 60))
DIED=0
while [ $SECONDS -lt $KILL_AT ]; do
	if ! game_alive; then
		echo "kernel-soak: gameserver died mid-run" >&2
		DIED=1
		break
	fi
	sleep 30
done

SEVERE=$(grep -c "SEVERE" "$LOG" || true)
FATAL=$(grep -c "FATAL" "$LOG" || true)
echo "kernel-soak: done: SEVERE=$SEVERE FATAL=$FATAL"

pkill -TERM -f "headless.*GameServer\.jar" 2>/dev/null || true
pkill -TERM -f "headless.*LoginServer\.jar" 2>/dev/null || true
sleep 8
pkill -KILL -f "headless.*GameServer\.jar" 2>/dev/null || true
pkill -KILL -f "headless.*LoginServer\.jar" 2>/dev/null || true

[ "$DIED" = "0" ] || { echo "kernel-soak: FAILED (gameserver died mid-run)" >&2; exit 1; }
[ "$SEVERE" = "0" ] && [ "$FATAL" = "0" ] || exit 1
[ -s "$SERVER/dist/game/log/BotAi-ticks.txt" ] || { echo "kernel-soak: BotAi-ticks.txt missing" >&2; exit 1; }
echo "kernel-soak: OK"
