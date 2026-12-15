#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-0.1] dev-stand: build the server with Ant under Homebrew openjdk@25
# (build.xml requires source/target 25) and deploy jars into dist/libs,
# where dist/game/GameServerTask.sh and dist/login/LoginServerTask.sh expect them.
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
if [ ! -x "$JAVA_HOME/bin/java" ]; then
	echo "dev-build: JAVA_HOME=$JAVA_HOME has no java binary (install: brew install openjdk@25)" >&2
	exit 1
fi
export JAVA_HOME PATH="$JAVA_HOME/bin:$PATH"

cd "$SERVER"
ant -q jar

# Deploy: ant writes jars to ../build/dist/libs (repo-root build/, gitignored).
mkdir -p dist/libs
cp -f "$ROOT/build/dist/libs/LoginServer.jar" "$ROOT/build/dist/libs/GameServer.jar" dist/libs/
echo "dev-build: OK -> $(ls dist/libs/*.jar | tr '\n' ' ')"
