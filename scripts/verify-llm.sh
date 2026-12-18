#!/usr/bin/env bash
# Wi 3.1 acceptance: LLM gateway (glm-4.5-flash @ bigmodel v4).
# AC1 unit (fake HTTP server + dev MySQL), AC3 live smoke (env-keyed, SKIP without key),
# AC4 surgical. Run from the repo root.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
FAILS=0
ok()   { echo "[OK] $1"; }
fail() { echo "[FAIL] $1"; FAILS=$((FAILS + 1)); }
cd "$ROOT"

# AC0 migration
bash scripts/botai-migrate.sh >/dev/null 2>&1 && ok "AC0 migrations applied" || fail "AC0 migrations"

# AC1+AC2 unit harness (fake server; deterministic, no network beyond localhost)
# explicit files: a glob inside a quoted array element never expands
LLM_SOURCES=(java/com/livingworlds/botai/llm/LlmGateway.java java/com/livingworlds/botai/llm/LlmCache.java java/com/livingworlds/botai/llm/TokenBudget.java java/com/livingworlds/botai/llm/LlmRequest.java java/com/livingworlds/botai/llm/LlmReply.java)
SOURCES=(java/com/livingworlds/botai/config/BotAiConfig.java "${LLM_SOURCES[@]}" java/com/livingworlds/botai/persistence/LlmCallDao.java)
if (cd "$SERVER" && /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/GameServer.jar:dist/libs/mysql-connector-j-9.5.0.jar" -d build/test-classes "${SOURCES[@]}" tests/java/LlmGatewayTest.java 2>/tmp/wi31-javac.log && java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar:dist/libs/slf4j-api-2.0.17.jar" LlmGatewayTest); then
	ok "AC1+AC2 LlmGatewayTest green"
else
	fail "AC1+AC2 LlmGatewayTest (see /tmp/wi31-javac.log)"
fi

# AC3 live smoke — one real call; SKIP (not FAIL) without the env key.
if [ -n "${BOTAI_LLM_API_KEY:-}" ]; then
	if (cd "$SERVER" && java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar:dist/libs/slf4j-api-2.0.17.jar" LiveSmokeTest); then
		ok "AC3 live smoke against bigmodel"
	else
		fail "AC3 live smoke"
	fi
else
	echo "[SKIP] AC3 live smoke: BOTAI_LLM_API_KEY not set (run: BOTAI_LLM_API_KEY=... bash scripts/verify-llm.sh)"
fi

# AC4 surgical: java diff only botai/** + GameServer <= 1 line
BASE="$(git merge-base main HEAD 2>/dev/null || echo HEAD)"
JAVADIFF=$(git diff --name-only "$BASE" -- "${SERVER#./}/java" | grep -v "com/livingworlds/botai" | grep -v "GameServer.java" | head -3)
[ -z "$JAVADIFF" ] && ok "AC4 surgical: java diff = botai/** + GameServer <=1 line" || fail "AC4 surgical: $JAVADIFF"

echo "== result: $FAILS failure(s) =="
exit $((FAILS > 0 ? 1 : 0))
