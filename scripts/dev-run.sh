#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-0.1] dev-stand: run login+gameserver on the dev schema.
#
# Usage:
#   dev-run.sh            start both servers in background, leave running
#   dev-run.sh --probe    acceptance boot test: start, wait for readiness
#                         marker, assert no SEVERE/FATAL in the boot log,
#                         stop everything, exit 0/1 (timeout 300 s)
#
# Logs: logs/dev-stand/{login,game}-stdout.log (repo root, gitignored).
# Ports: login 2106/9014, game 7777 (dist/*/config/Server.ini).
# GUI disabled via -Djava.awt.headless=true (config EnableGUI=True is for
# desktop use).
# =============================================================================
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
LOGDIR="$ROOT/logs/dev-stand"
PROBE="${1:-}"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"
JAVA_BIN="$JAVA_HOME/bin/java"

# Optional local secrets, gitignored: BOTAI_LLM_API_KEY and friends. The
# engine reads BOTAI_LLM_API_KEY from the environment (never the tracked ini).
if [ -f "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/.env.local" ]; then
	set -a # every assignment in the secrets file exports to the launched JVM
	. "$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/.env.local"
	set +a
fi

LOGIN_PORT=9014
GAME_PORT=7777
GAME_LOG="$LOGDIR/game-stdout.log"
LOGIN_LOG="$LOGDIR/login-stdout.log"
PROBE_TIMEOUT=600

port_open() { nc -z 127.0.0.1 "$1" 2>/dev/null; }

wait_port() { # host_port timeout_s
	local waited=0
	until port_open "$1"; do
		sleep 2
		waited=$((waited + 2))
		[ "$waited" -ge "$2" ] && return 1
	done
	return 0
}

start_login() {
	mkdir -p "$SERVER/dist/login/log" "$LOGDIR"
	(cd "$SERVER/dist/login" && nohup "$JAVA_BIN" $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/LoginServer.jar >"$LOGIN_LOG" 2>&1 & echo $! >"$LOGDIR/login.pid")
}

start_game() {
	mkdir -p "$SERVER/dist/game/log" "$LOGDIR"
	(cd "$SERVER/dist/game" && nohup "$JAVA_BIN" $(cat java.cfg) -Djava.awt.headless=true -jar ../libs/GameServer.jar >"$GAME_LOG" 2>&1 & echo $! >"$LOGDIR/game.pid")
}

game_alive() {
	# The game log receives LivingPopulation lines at least every minute;
	# an mtime older than 3 minutes means the server is gone (virtual pids lie).
	[ -n "$(find "$GAME_LOG" -mmin -3 2>/dev/null)" ]
}

stop_all() {
	# The harness intercepts `nohup` and hands out virtual pids, so pidfiles
	# cannot be trusted for kill. Stop by command-line signature instead
	# (our launches always pass -Djava.awt.headless=true) and escalate to KILL.
	pkill -TERM -f "headless.*GameServer\.jar" 2>/dev/null || true
	pkill -TERM -f "headless.*LoginServer\.jar" 2>/dev/null || true
	for i in 1 2 3 4 5 6; do
		sleep 2
		pgrep -f "headless.*GameServer\.jar" >/dev/null || pgrep -f "headless.*LoginServer\.jar" >/dev/null || break
	done
	pkill -KILL -f "headless.*GameServer\.jar" 2>/dev/null || true
	pkill -KILL -f "headless.*LoginServer\.jar" 2>/dev/null || true
	rm -f "$LOGDIR/game.pid" "$LOGDIR/login.pid"
	# Wait for ports to actually close so a following probe can rebind.
	for p in $GAME_PORT $LOGIN_PORT 2106; do
		local waited=0
		while port_open "$p"; do
			sleep 1
			waited=$((waited + 1))
			[ "$waited" -ge 20 ] && break
		done
	done
}

trap stop_all EXIT

start_login
if ! wait_port "$LOGIN_PORT" 60; then
	echo "dev-run: login server did not open :$LOGIN_PORT within 60 s" >&2
	tail -20 "$LOGIN_LOG" >&2
	exit 1
fi
echo "dev-run: login up (:$LOGIN_PORT)"

start_game
echo "dev-run: game starting..."

if [ "$PROBE" != "--probe" ]; then
	trap - EXIT
	echo "dev-run: stand running; stop with: kill \$(cat $LOGDIR/game.pid $LOGDIR/login.pid)"
	exit 0
fi

# --- probe mode -------------------------------------------------------------
echo "dev-run: probing for readiness marker (timeout ${PROBE_TIMEOUT}s)..."
ELAPSED=0
MARKER=""
while [ "$ELAPSED" -lt "$PROBE_TIMEOUT" ]; do
	if grep -q "Server loaded in" "$GAME_LOG" 2>/dev/null; then
		MARKER=1
		break
	fi
	if ! game_alive; then
		echo "dev-run: PROBE FAIL — gameserver process died (log stale)" >&2
		tail -30 "$GAME_LOG" >&2
		exit 1
	fi
	sleep 3
	ELAPSED=$((ELAPSED + 3))
done

if [ -z "$MARKER" ]; then
	echo "dev-run: PROBE FAIL — no readiness marker within ${PROBE_TIMEOUT}s" >&2
	tail -30 "$GAME_LOG" >&2
	exit 1
fi

sleep 5 # let post-boot sections (login registration etc.) settle
if grep -n "SEVERE\|FATAL" "$GAME_LOG" | grep -v "headless\|Desktop"; then
	echo "dev-run: PROBE FAIL — SEVERE/FATAL during boot" >&2
	exit 1
fi

# The listener binds shortly after the marker; a populated bot table makes
# the whole boot take minutes, so poll the port for up to 90 s.
PORT_WAITED=0
until port_open "$GAME_PORT"; do
	sleep 5
	PORT_WAITED=$((PORT_WAITED + 5))
	[ "$PORT_WAITED" -ge 90 ] && { echo "dev-run: PROBE FAIL — game port :$GAME_PORT not listening" >&2; exit 1; }
done
echo "dev-run: PROBE OK — booted in ${ELAPSED}s, no SEVERE/FATAL, :$GAME_PORT listening (port +${PORT_WAITED}s)"
exit 0
