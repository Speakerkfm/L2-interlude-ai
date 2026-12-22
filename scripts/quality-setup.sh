#!/usr/bin/env bash
# =============================================================================
# Quality toolchain (stage 1 of the 2026-12-22 quality plan): pins PMD and
# JaCoCo under <server>/build/quality (gitignored). Checksums are verified;
# re-runs are no-ops. Consumed by scripts/quality-check.sh (PMD ratchet),
# tests/run_all.sh (JaCoCo coverage gate) and .github/workflows/code-quality.yml.
#
# Needs: curl, unzip, python3, a JDK (JAVA_HOME or /opt/homebrew/opt/openjdk@25).
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
Q="$SERVER/build/quality"

PMD_VERSION="7.30.0"
PMD_SHA256="14fbf34dbcb51e895e27c33898cd6d7e9d028b1cc22ae23a5e8b100f7538446e"
PMD_URL="https://github.com/pmd/pmd/releases/download/pmd_releases/${PMD_VERSION}/pmd-dist-${PMD_VERSION}-bin.zip"

JACOCO_VERSION="0.8.16"
JACOCO_BASE="https://repo1.maven.org/maven2/org/jacoco"
JACOCO_AGENT_SHA1="4325ec32eef129534b61041814d25ec88e3023ce"
JACOCO_CLI_SHA1="00718402b9bf534b3c8dceb66408b3c568907e64"

JAVA_HOME="${JAVA_HOME:-/opt/homebrew/opt/openjdk@25}"
export PATH="$JAVA_HOME/bin:$PATH"

sha256_of()
{
	if command -v sha256sum >/dev/null 2>&1; then sha256sum "$1" | cut -d' ' -f1
	else shasum -a 256 "$1" | cut -d' ' -f1
	fi
}

sha1_of()
{
	if command -v sha1sum >/dev/null 2>&1; then sha1sum "$1" | cut -d' ' -f1
	else shasum "$1" | cut -d' ' -f1
	fi
}

mkdir -p "$Q/jacoco"

if [ ! -x "$Q/pmd-bin-$PMD_VERSION/bin/pmd" ]; then
	echo "quality-setup: fetching PMD $PMD_VERSION (one-time, ~135 MB)..."
	curl -fsSL --retry 3 -o "$Q/pmd-dist.zip" "$PMD_URL"
	if [ "$(sha256_of "$Q/pmd-dist.zip")" != "$PMD_SHA256" ]; then
		echo "quality-setup: PMD zip checksum mismatch - refusing to install." >&2
		exit 1
	fi
	unzip -q -o "$Q/pmd-dist.zip" -d "$Q"
	rm -f "$Q/pmd-dist.zip"
else
	echo "quality-setup: PMD $PMD_VERSION already present."
fi

fetch_jar()
{
	# fetch_jar <maven-path> <sha1> <stable-name>
	local url="$JACOCO_BASE/$1" dest="$Q/jacoco/$3"
	if [ -f "$dest" ]; then
		return 0
	fi
	curl -fsSL --retry 3 -o "$dest.tmp" "$url"
	if [ "$(sha1_of "$dest.tmp")" != "$2" ]; then
		echo "quality-setup: checksum mismatch for $3 - refusing to install." >&2
		exit 1
	fi
	mv "$dest.tmp" "$dest"
	echo "quality-setup: fetched $3 ($JACOCO_VERSION)."
}

fetch_jar "org.jacoco.agent/$JACOCO_VERSION/org.jacoco.agent-$JACOCO_VERSION-runtime.jar" "$JACOCO_AGENT_SHA1" "jacocoagent.jar"
fetch_jar "org.jacoco.cli/$JACOCO_VERSION/org.jacoco.cli-$JACOCO_VERSION-nodeps.jar" "$JACOCO_CLI_SHA1" "jacococli.jar"

echo "quality-setup: OK -> $Q (pmd $PMD_VERSION, jacoco $JACOCO_VERSION)"
