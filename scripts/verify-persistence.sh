#!/usr/bin/env bash
# Wi 2.1 persistence-core acceptance. Boots the server (AC3): run only when
# no other soak holds the stand.
# Usage: [WI21_MINUTES=10] scripts/verify-persistence.sh
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
cd "$SERVER"
JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
WI21_MINUTES="${WI21_MINUTES:-10}"
FAILURES=0
ok() { echo "[OK] $*"; }
fail() { echo "[FAIL] $*"; FAILURES=$((FAILURES + 1)); }

# AC1: build
if ./../scripts/dev-build.sh >/tmp/wi21-build.log 2>&1; then ok "AC1 build green"; else fail "AC1 build (see /tmp/wi21-build.log)"; fi

# AC2: DAO harness against the dev schema
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/mysql-connector-j-9.5.0.jar" -d build/test-classes java/com/livingworlds/botai/persistence/*.java tests/java/PersistenceDaoTest.java \
	&& java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar" PersistenceDaoTest | tail -1 | grep -q "OK (0 failures)"; then
	ok "AC2 PersistenceDaoTest green"
else
	fail "AC2 PersistenceDaoTest"
fi

# AC3: boot with botAi on; profiles seeded; grudge survives restart
CONFIG_FILES=("$SERVER/dist/game/modules/living-population/config/module.ini" "$SERVER/dist/game/modules/living-measure/config/module.ini" "$SERVER/dist/game/config/Custom/BotAi.ini")
config_hash() { shasum -a 256 "${CONFIG_FILES[@]}" | cut -d' ' -f1-99 | shasum -a 256 | cut -d' ' -f1; }
CONFIG_BEFORE=$(config_hash)

mysql -uroot l2jmobiusinterlude_dev -e "TRUNCATE TABLE bot_profile; TRUNCATE TABLE bot_grudge;"
GRUDGE_MARKER=$(mysql -uroot l2jmobiusinterlude_dev -N -e "INSERT INTO bot_grudge (victim_id,killer_id,killer_is_pc,spot,severity,decay_at,settled) VALUES (1,2,1,'AcceptanceSpot',3,NULL,0); SELECT LAST_INSERT_ID();")

if ! "$ROOT/scripts/kernel-soak.sh" "$WI21_MINUTES" >/tmp/wi21-smoke.log 2>&1; then
	fail "AC3 kernel-soak (see /tmp/wi21-smoke.log)"
else
	SEEDED=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM bot_profile;")
	if [ "${SEEDED:-0}" -ge 10 ]; then ok "AC3 profiles seeded ($SEEDED rows)"; else fail "AC3 seeding: only ${SEEDED:-0} profiles"; fi
fi

# grudge survives (DoD phase-2 early evidence): row still open after server restarts
SURVIVOR=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM bot_grudge WHERE id=$GRUDGE_MARKER AND settled=0;")
if [ "${SURVIVOR:-0}" = "1" ]; then ok "AC3 grudge survives restart"; else fail "AC3 grudge survived: got ${SURVIVOR:-0}"; fi
mysql -uroot l2jmobiusinterlude_dev -e "DELETE FROM bot_grudge WHERE id=$GRUDGE_MARKER;"

# AC4: surgical + configs restored
if git -C "$ROOT" diff --quiet main -- ":(exclude)L2J_Mobius_CT_0_Interlude github/java/com/livingworlds/botai" ":(exclude)L2J_Mobius_CT_0_Interlude github/java/org/l2jmobius/gameserver/GameServer.java" -- "L2J_Mobius_CT_0_Interlude github/java"; then
	ok "AC4 surgical"
else
	fail "AC4: java/ touched outside botai/**"
fi
GAMESERVER_LINES=$(git -C "$ROOT" diff main --numstat -- "L2J_Mobius_CT_0_Interlude github/java/org/l2jmobius/gameserver/GameServer.java" | awk '{print $1+0}')
if [ "${GAMESERVER_LINES:-0}" -le 1 ]; then ok "AC4 GameServer <=1 line"; else fail "AC4 GameServer grew by $GAMESERVER_LINES"; fi
if [ "$(config_hash)" = "$CONFIG_BEFORE" ]; then ok "AC4 configs restored"; else fail "AC4 configs left dirty"; fi

echo "== result: $FAILURES failure(s) =="
exit $((FAILURES > 0))
