#!/usr/bin/env bash
# =============================================================================
# Wi [PHASE-0.1] dev-stand: (re)create the dev database schema
# l2jmobiusinterlude_dev from dist/db_installer SQL files.
#
# Fresh-install semantics: the dev schema is DROPPED and recreated on every
# run (idempotent, wipes only dev data; the production schema
# l2jmobiusinterlude is never touched).
# DB credentials: local MariaDB root over unix socket (no password).
# =============================================================================
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SERVER="$ROOT/L2J_Mobius_CT_0_Interlude github"
DEV_DB="l2jmobiusinterlude_dev"
SQL="$SERVER/dist/db_installer/sql"

mysql() { command mysql -uroot --default-character-set=utf8 "$@"; }

mysql -e "DROP DATABASE IF EXISTS \`$DEV_DB\`;"
mysql -e "CREATE DATABASE \`$DEV_DB\` CHARACTER SET utf8 COLLATE utf8_general_ci;"

for f in "$SQL"/login/*.sql "$SQL"/game/*.sql "$SQL"/raidboss_spawnlist_fix_*.sql; do
	[ -f "$f" ] || continue
	mysql "$DEV_DB" < "$f" || { echo "dev-db-install: FAILED on $f" >&2; exit 1; }
done

TABLES=$(mysql -N -e "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='$DEV_DB';")
echo "dev-db-install: OK -> $DEV_DB, $TABLES tables"
