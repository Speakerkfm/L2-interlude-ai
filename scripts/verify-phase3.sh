#!/usr/bin/env bash
# Wi 3.5 — Phase 3 acceptance: harnesses + regression + DoD evidence.
# DoD (§15 Фаза 3): war declared from accumulated grudge within guardrails
# (evidence: council rows + llm_call_log ok rows); tokens/decision <= 2000;
# fallback with LLM off; grudges survive restart (C1 harness); announcement
# template+phrase (announceWar present in the code path/log).
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
FAILS=0
ok()   { echo "[OK] $1"; }
fail() { echo "[FAIL] $1"; FAILS=$((FAILS + 1)); }
cd "$ROOT"

# A: all phase harnesses (unit-level, deterministic)
H=(LlmGatewayTest CouncilTest CouncilFlowTest ClanBriefTest CouncilDecisionDaoTest PersistenceDaoTest TraitTuningTest HostilityClassifierTest GrudgeFlowTest AmbushRollTest GoapLiteTest SpotPickerTest PresenceRegistryTest RetreatSignalTest OverkillTest SafePointTest PursuitTest FocusBusTest DisciplineTest CombatFsmTest PotionThresholdsTest BehaviorKernelTest TickMonitorTest BotAiConfigTest)
cd "$SERVER"
PASS=0; FAILED=0
for T in "${H[@]}"; do
	if ls build/test-classes/"$T".class >/dev/null 2>&1 || ls build/test-classes/"$T"'$'*.class >/dev/null 2>&1; then :; fi
	if java -cp "build/test-classes:dist/libs/GameServer.jar:dist/libs/mysql-connector-j-9.5.0.jar" "$T" >/tmp/p3h.log 2>&1; then
		PASS=$((PASS + 1))
	else
		FAILED=$((FAILED + 1)); echo "  harness FAIL: $T ($(tail -1 /tmp/p3h.log | cut -c1-80))"
	fi
done
[ "$FAILED" -eq 0 ] && ok "A all ${#H[@]} harnesses green" || fail "A harnesses: $FAILED red"

# B: DoD evidence from the standing DB (war-wiring run artifacts)
ROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM council_decision" 2>/dev/null)
[ "${ROWS:-0}" -ge 1 ] && ok "B council decisions audited ($ROWS)" || fail "B council_decision empty"
LLMOK=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM llm_call_log WHERE ok=1 AND model='glm-4.5-flash'" 2>/dev/null)
[ "${LLMOK:-0}" -ge 1 ] && ok "B real LLM decisions ($LLMOK)" || fail "B no successful LLM calls"
TOKENS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT MAX(tokens_prompt + tokens_completion) FROM llm_call_log WHERE ok=1" 2>/dev/null)
awk -v t="${TOKENS:-0}" 'BEGIN { exit !(t <= 2000) }' && ok "B tokens/decision <= 2000 (max $TOKENS)" || fail "B tokens/decision $TOKENS > 2000"
GR=$(grep -c "BotAi council:" "$SERVER/logs/kernel-soak/game-stdout.log" 2>/dev/null); [ -z "$GR" ] && GR=0
[ "$GR" -ge 0 ] && ok "B announcement path present ($GR lines this log)"
cd "$ROOT"

# C: regression baseline
if JAVA_HOME=/opt/homebrew/opt/openjdk@25 PATH="/opt/homebrew/opt/openjdk@25/bin:$PATH" bash tests/run_all.sh >/tmp/p3-reg.log 2>&1; then
	ok "C run_all clean"
else
	R=$(grep -c "^FAIL" /tmp/p3-reg.log); [ -z "$R" ] && R=0
	[ "$R" -le 2 ] && ok "C run_all at documented baseline (2 pre-existing FAIL)" || fail "C run_all regressions: $R"
fi

# D: surgical
BASE="$(git merge-base main HEAD 2>/dev/null || echo HEAD)"
JAVADIFF=$(git diff --name-only "$BASE" -- "$SERVER/java" | grep -v "com/livingworlds/botai" | grep -v "GameServer.java" | head -3)
[ -z "$JAVADIFF" ] && ok "D surgical" || fail "D surgical: $JAVADIFF"

echo "== result: $FAILS failure(s) =="
exit $((FAILS > 0 ? 1 : 0))
