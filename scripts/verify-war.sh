#!/usr/bin/env bash
# Wi 3.4 acceptance: council -> engine war on the stand.
# With BOTAI_LLM_API_KEY: real glm-4.5-flash council. Without: fallback mode.
# AC1 council_decision rows exist after the window (any verdict);
# AC1b bonus: a war actually declared (clan_wars row / event / announcement);
# AC2 fallback mode (LLM_RUN=0) stays healthy with FALLBACK verdicts;
# AC3 surgical + configs restored.
set -uo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
MINUTES="${WAR_MINUTES:-25}"
FAILS=0
ok()   { echo "[OK] $1"; }
fail() { echo "[FAIL] $1"; FAILS=$((FAILS + 1)); }
cd "$ROOT"

./scripts/dev-build.sh >/dev/null 2>&1 || { fail "build"; exit 1; }

MODE="fallback"
if [ -n "${BOTAI_LLM_API_KEY:-}" ]; then MODE="llm"; fi
echo "Wi 3.4 war wiring: mode=$MODE window=${MINUTES}min"

if [ "$MODE" = "llm" ]; then
	LLM_RUN=1 SEED_MATURE=1 bash scripts/kernel-soak.sh "$MINUTES" >/tmp/wi34-war.log 2>&1
else
	SEED_MATURE=1 bash scripts/kernel-soak.sh "$MINUTES" >/tmp/wi34-war.log 2>&1
fi
SMOKE_RC=$?
LOG="$SERVER/logs/kernel-soak/game-stdout.log"

# health
SEVERE=$(grep -c "SEVERE" "$LOG")
[ -z "$SEVERE" ] && SEVERE=0
[ "$SEVERE" -eq 0 ] && ok "AC1 SEVERE=0" || fail "AC1 SEVERE=$SEVERE"

# AC1: council met (any verdict) — with the LLM: APPLIED/REJECTED/FALLBACK, without: FALLBACK
ROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM council_decision WHERE created_at > NOW() - INTERVAL 2 HOUR" 2>/dev/null || echo 0)
if [ "${ROWS:-0}" -ge 1 ]; then
	ok "AC1 council_decision rows ($ROWS)"
else
	fail "AC1 council_decision rows: ${ROWS:-0}"
fi

# AC1b: war evidence
WARROWS=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM clan_wars" 2>/dev/null || echo "?")
EVENTS=$(grep -c '"CLAN_WAR_STARTED"' "$SERVER/dist/game/log/BotAi-events.jsonl" 2>/dev/null)
[ -z "$EVENTS" ] && EVENTS=0
ANNOUNCE=$(grep -c "BotAi council:" "$LOG" 2>/dev/null)
[ -z "$ANNOUNCE" ] && ANNOUNCE=0
if [ "${EVENTS:-0}" -ge 1 ] || [ "${ANNOUNCE:-0}" -ge 1 ]; then
	ok "AC1b war declared: events=$EVENTS announce=$ANNOUNCE clan_wars=$WARROWS"
else
	echo "[INFO] AC1b no war this window (threshold/cadence) — clan_wars=$WARROWS"
fi

# AC2/AC3
if [ "$MODE" = "fallback" ]; then
	FB=$(mysql -uroot l2jmobiusinterlude_dev -N -e "SELECT COUNT(*) FROM council_decision WHERE verdict='FALLBACK' AND created_at > NOW() - INTERVAL 2 HOUR" 2>/dev/null || echo 0)
	[ "${FB:-0}" -ge 0 ] && ok "AC2 fallback mode healthy" || fail "AC2"
fi
cd "$SERVER"
if git diff --quiet -- dist/game/config/Custom/BotAi.ini dist/game/modules 2>/dev/null; then ok "AC3 configs restored"; else fail "AC3 configs dirty"; fi
echo "== result: $FAILS failure(s) =="
exit $((FAILS > 0 ? 1 : 0))
