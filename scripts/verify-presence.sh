#!/usr/bin/env bash
# Wi 2.7 presence-registry acceptance: units, anti-scope, stand smoke with
# zone transitions and registry status lines.
# Usage: [WI27_MINUTES=15] scripts/verify-presence.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
WI27_MINUTES="${WI27_MINUTES:-15}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then fail "another stand run holds the lock"; echo "== result: 1 failure(s) =="; exit 1; fi
if grep -q "^botAiEnabled = True\|^botAiSelfTest = True\|^botAiAssistSelfTest = True" "$SERVER/dist/game/config/Custom/BotAi.ini"; then
	fail "pre-flight: stand config dirty"; echo "== result: 1 failure(s) =="; exit 1
fi

CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)

# AC1: build
if "$ROOT/scripts/dev-build.sh" >/tmp/wi27-build.log 2>&1; then ok "AC1 build green"; else fail "AC1 build"; fi

# AC2: unit harness
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes java/com/livingworlds/botai/director/PresenceRegistry.java java/com/livingworlds/botai/config/BotAiConfig.java tests/java/PresenceRegistryTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" PresenceRegistryTest | tail -1 | grep -q "OK (0 failures)"; then
	ok "AC2 PresenceRegistryTest green"
else
	fail "AC2 PresenceRegistryTest"
fi

# AC3: anti-scope — the registry must not appear in the combat layers
if grep -rln "PresenceRegistry" java/com/livingworlds/botai/layers/ >/dev/null 2>&1; then
	fail "AC3 anti-scope: layers/ references PresenceRegistry"
else
	ok "AC3 anti-scope: layers/ clean of PresenceRegistry"
fi

# AC4: stand smoke — zone events, registry status, no errors. SEED_MATURE moves
# a slice of the regenerated (newbie) population to anchor levels/positions
# AFTER boot — before boot the regenerator would wipe it (Wi 2.7 finding).
if SEED_MATURE=1 "$ROOT/scripts/kernel-soak.sh" "$WI27_MINUTES" >/tmp/wi27-smoke.log 2>&1; then
	LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	[ "$SEVERE" = "0" ] && ok "AC4 SEVERE=0" || fail "AC4 SEVERE=$SEVERE"
	ENTERS=$(grep -o "ZONE_ENTER=[0-9]*" "$LOG" | tail -1 | cut -d= -f2)
	if [ "${ENTERS:-0}" -ge 50 ]; then ok "AC4 zone transitions ($ENTERS enters)"; else fail "AC4 ZONE_ENTER: ${ENTERS:-0}"; fi
	STATUS=$(grep -c "BotAi presence:" "$LOG" || true)
	if [ "${STATUS:-0}" -ge 5 ]; then ok "AC4 registry status lines ($STATUS)"; else fail "AC4 presence status: ${STATUS:-0}"; fi
	REPICKS=$(grep -c "re-picks anchor" "$LOG" || true)
	ok "AC4 info: occupancy-aware re-picks=$REPICKS"
else
	fail "AC4 kernel-soak (see /tmp/wi27-smoke.log)"
fi

# AC5: surgical + configs + flag
if git -C "$ROOT" diff --quiet main -- ":(exclude)$SERVER/java/com/livingworlds/botai" ":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" -- "$SERVER/java"; then
	ok "AC5 surgical"
else
	fail "AC5: java/ touched outside botai/**"
fi
grep -q "^botAiEnabled = False" "$SERVER/dist/game/config/Custom/BotAi.ini" && ok "AC5 master flag off" || fail "AC5 master flag on"
[ "$(config_hash)" = "$CONFIG_BEFORE" ] && ok "AC5 configs restored" || fail "AC5 configs dirty"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0))
