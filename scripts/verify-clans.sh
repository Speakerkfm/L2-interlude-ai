#!/usr/bin/env bash
# Wi 3.2 acceptance: clan-bridge (brief builder + council audit DAO).
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
FAILS=0
ok()   { echo "[OK] $1"; }
fail() { echo "[FAIL] $1"; FAILS=$((FAILS + 1)); }
cd "$ROOT"

# AC3 migration (idempotent double-apply)
bash scripts/botai-migrate.sh >/dev/null 2>&1 && bash scripts/botai-migrate.sh >/dev/null 2>&1 && ok "AC3 migrations idempotent" || fail "AC3 migrations"

SOURCES=(java/com/livingworlds/botai/social/ClanBrief.java)
cd "$SERVER"
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/GameServer.jar:dist/libs/mysql-connector-j-9.5.0.jar" -d build/test-classes "${SOURCES[@]}" java/com/livingworlds/botai/persistence/CouncilDecisionDao.java tests/java/ClanBriefTest.java tests/java/CouncilDecisionDaoTest.java 2>/tmp/wi32-javac.log \
	&& java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar" ClanBriefTest \
	&& java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar" CouncilDecisionDaoTest; then
	ok "AC1+AC2 ClanBriefTest + CouncilDecisionDaoTest green"
else
	fail "AC1+AC2 harnesses (see /tmp/wi32-javac.log)"
fi
cd "$ROOT"

# AC4 surgical
BASE="$(git merge-base main HEAD 2>/dev/null || echo HEAD)"
JAVADIFF=$(git diff --name-only "$BASE" -- "$SERVER/java" | grep -v "com/livingworlds/botai" | grep -v "GameServer.java" | head -3)
[ -z "$JAVADIFF" ] && ok "AC4 surgical" || fail "AC4 surgical: $JAVADIFF"

echo "== result: $FAILS failure(s) =="
exit $((FAILS > 0 ? 1 : 0))
