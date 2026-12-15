#!/usr/bin/env bash
# Wi 2.1: apply botai SQL migrations to the dev schema. Idempotent.
# Usage: scripts/botai-migrate.sh [schema]   (default: l2jmobiusinterlude_dev)
set -euo pipefail
SCHEMA="${1:-l2jmobiusinterlude_dev}"
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
for f in "$ROOT"/sql/botai-*.sql; do
	echo "applying $(basename "$f")"
	mysql -uroot "$SCHEMA" < "$f"
done
mysql -uroot "$SCHEMA" -e "SHOW TABLES LIKE 'bot_%';"
