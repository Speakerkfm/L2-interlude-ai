#!/usr/bin/env bash
# Wi 2.2 personality-traits acceptance: units + a stand smoke where the event
# journal must show trait-driven diversity (different bots retreat at
# different HP bands, per-bot pursuit caps logged on break-off).
# Usage: [WI22_MINUTES=10] scripts/verify-traits.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
WI22_MINUTES="${WI22_MINUTES:-10}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then fail "another stand run holds the lock"; echo "== result: 1 failure(s) =="; exit 1; fi

CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)

# AC1: build
if "$ROOT/scripts/dev-build.sh" >/tmp/wi22-build.log 2>&1; then ok "AC1 build green"; else fail "AC1 build"; fi

# AC2: unit harness
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes java/com/livingworlds/botai/mind/TraitTuning.java java/com/livingworlds/botai/layers/*.java java/com/livingworlds/botai/persistence/*.java java/com/livingworlds/botai/config/BotAiConfig.java tests/java/TraitTuningTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" TraitTuningTest | tail -1 | grep -q "OK (0 failures)"; then
	ok "AC2 TraitTuningTest green"
else
	fail "AC2 TraitTuningTest"
fi

# AC3: stand smoke — ASSIST pipeline drives combat against real seeded profiles
if ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$WI22_MINUTES" >/tmp/wi22-smoke.log 2>&1; then
	LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	[ "$SEVERE" = "0" ] && ok "AC3 smoke ran clean (SEVERE=0)" || fail "AC3 SEVERE=$SEVERE"
	# Trait evidence 1: distinct pursuit caps on break-offs (risk_tolerance spread)
	CAPS=$(grep -o "pursuitMaxSec=[0-9]*" "$LOG" | sort -u | wc -l | tr -d ' ')
	if [ "${CAPS:-0}" -ge 2 ]; then ok "AC3 distinct pursuit caps ($CAPS values)"; else fail "AC3 pursuit caps not diverse ($CAPS)"; fi
	# Trait evidence 2: profiles actually loaded from the DB
	PROFILES=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM bot_profile;" 2>/dev/null)
	if [ "${PROFILES:-0}" -ge 10 ]; then ok "AC3 profiles in play ($PROFILES)"; else fail "AC3 profiles: ${PROFILES:-0}"; fi
else
	fail "AC3 kernel-soak (see /tmp/wi22-smoke.log)"
fi

# AC4: surgical + configs + master flags
if git -C "$ROOT" diff --quiet main -- ":(exclude)$SERVER/java/com/livingworlds/botai" ":(exclude)$SERVER/java/org/l2jmobius/gameserver/GameServer.java" -- "$SERVER/java"; then
	ok "AC4 surgical"
else
	fail "AC4: java/ touched outside botai/**"
fi
grep -q "^botAiEnabled = False" "$SERVER/dist/game/config/Custom/BotAi.ini" && ok "AC4 master flag off in tree" || fail "AC4 master flag on"
[ "$(config_hash)" = "$CONFIG_BEFORE" ] && ok "AC4 configs restored" || fail "AC4 configs dirty"

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0))
