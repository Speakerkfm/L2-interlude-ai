#!/usr/bin/env bash
# Wi 3.3 acceptance: council (parse/guardrails/fallback/ledger + full pipeline).
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
FAILS=0
ok()   { echo "[OK] $1"; }
fail() { echo "[FAIL] $1"; FAILS=$((FAILS + 1)); }
cd "$SERVER"
SOURCES=(java/com/livingworlds/botai/social/ClanBrief.java java/com/livingworlds/botai/social/CouncilLedger.java java/com/livingworlds/botai/social/FallbackPolicy.java java/com/livingworlds/botai/social/ClanCouncil.java java/com/livingworlds/botai/mind/CouncilDecision.java java/com/livingworlds/botai/mind/Guardrails.java java/com/livingworlds/botai/llm/LlmGateway.java java/com/livingworlds/botai/llm/LlmCache.java java/com/livingworlds/botai/llm/TokenBudget.java java/com/livingworlds/botai/llm/LlmRequest.java java/com/livingworlds/botai/llm/LlmReply.java java/com/livingworlds/botai/persistence/LlmCallDao.java java/com/livingworlds/botai/persistence/CouncilDecisionDao.java java/com/livingworlds/botai/config/BotAiConfig.java)
if /opt/homebrew/opt/openjdk@25/bin/javac -cp "dist/libs/GameServer.jar:dist/libs/mysql-connector-j-9.5.0.jar" -d build/test-classes "${SOURCES[@]}" tests/java/CouncilTest.java tests/java/CouncilFlowTest.java 2>/tmp/wi33-javac.log \
	&& java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar" CouncilTest \
	&& java -cp "build/test-classes:dist/libs/mysql-connector-j-9.5.0.jar" CouncilFlowTest; then
	ok "AC1+AC2 council harnesses green"
else
	fail "AC1+AC2 (see /tmp/wi33-javac.log)"
fi
cd "$ROOT"
BASE="$(git merge-base main HEAD 2>/dev/null || echo HEAD)"
JAVADIFF=$(git diff --name-only "$BASE" -- "$SERVER/java" | grep -v "com/livingworlds/botai" | grep -v "GameServer.java" | head -3)
[ -z "$JAVADIFF" ] && ok "AC3 surgical" || fail "AC3 surgical: $JAVADIFF"
echo "== result: $FAILS failure(s) =="
exit $((FAILS > 0 ? 1 : 0))
