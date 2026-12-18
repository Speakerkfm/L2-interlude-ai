#!/usr/bin/env bash
# Wi 2.4 field-pvp-pk acceptance: units, no-bot-immunity inspection, smoke.
# Usage: [WI24_MINUTES=10] scripts/verify-pk.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
WI24_MINUTES="${WI24_MINUTES:-10}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

exec 9>/tmp/l2-stand.lock
if ! flock -n 9; then fail "another stand run holds the lock"; echo "== result: 1 failure(s) =="; exit 1; fi

CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)

# AC1: build
if "$ROOT/scripts/dev-build.sh" >/tmp/wi24-build.log 2>&1; then ok "AC1 build green"; else fail "AC1 build"; fi

# AC2: units
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/*" -d build/test-classes java/com/livingworlds/botai/mind/KarmaPolicy.java java/com/livingworlds/botai/mind/GrudgeService.java java/com/livingworlds/botai/persistence/*.java java/com/livingworlds/botai/events/*.java java/com/livingworlds/botai/config/BotAiConfig.java tests/java/KarmaPolicyTest.java tests/java/GrudgePkWeightTest.java \
	&& java -cp "build/test-classes:dist/libs/GameServer.jar" KarmaPolicyTest | tail -1 | grep -q "OK (0 failures)" \
	&& java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar:dist/libs/GameServer.jar" GrudgePkWeightTest | tail -1 | grep -q "OK (0 failures)"; then
	ok "AC2 KarmaPolicyTest + GrudgePkWeightTest green"
else
	fail "AC2 units"
fi

# AC3: no-bot-immunity inspection — botai never writes karma/pvp flag
if ! grep -rn "setKarma\|setPvpFlag" java/com/livingworlds/botai/ >/tmp/wi24-immunity.txt 2>&1; then
	ok "AC3 no immunity writes in botai/"
else
	fail "AC3 botai writes karma/pvpflag: $(cat /tmp/wi24-immunity.txt | head -2)"
fi

# AC4: smoke without regressions
if ASSIST=1 "$ROOT/scripts/kernel-soak.sh" "$WI24_MINUTES" >/tmp/wi24-smoke.log 2>&1; then
	LOG="$ROOT/logs/kernel-soak/game-stdout.log"
	SEVERE=$(grep -c "SEVERE" "$LOG" || true)
	[ "$SEVERE" = "0" ] && ok "AC4 smoke clean (SEVERE=0)" || fail "AC4 SEVERE=$SEVERE"
else
	fail "AC4 kernel-soak (see /tmp/wi24-smoke.log)"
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
