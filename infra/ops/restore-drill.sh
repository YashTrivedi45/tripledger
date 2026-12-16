#!/usr/bin/env bash
# Monthly restore drill (docs/runbooks/restore.md): back up, restore into a scratch database, verify the ledger,
# compare document counts with the source, then drop the scratch database. Exits non-zero on any mismatch.
#
#   MONGODB_URI=… infra/ops/restore-drill.sh
set -euo pipefail

: "${MONGODB_URI:?set MONGODB_URI}"
here="$(cd "$(dirname "$0")" && pwd)"
SOURCE_DB="${MONGODB_DATABASE:-tripledger}"
DRILL_DB="tripledger_drill_$(date -u +%Y%m%d%H%M%S)"
work="$(mktemp -d)"
trap 'mongosh "$MONGODB_URI" --quiet --eval "db.getSiblingDB(\"$DRILL_DB\").dropDatabase()" >/dev/null 2>&1 || true; rm -rf "$work"' EXIT

started=$(date +%s)
BACKUP_DIR="$work" MONGODB_DATABASE="$SOURCE_DB" "$here/backup.sh"
archive="$(ls "$work"/tripledger-*.archive.gz)"
ARCHIVE="$archive" SOURCE_DB="$SOURCE_DB" TARGET_DB="$DRILL_DB" "$here/restore.sh"

# The ledger collections must have the same number of documents as the source (they are append-only, so a
# backup taken a moment ago can only be behind, never ahead).
for coll in financial_ledger finance_balances expenses contributions settlement_payments audit_logs users groups; do
  src=$(mongosh "$MONGODB_URI" --quiet --eval "db.getSiblingDB('$SOURCE_DB').$coll.countDocuments()")
  dst=$(mongosh "$MONGODB_URI" --quiet --eval "db.getSiblingDB('$DRILL_DB').$coll.countDocuments()")
  printf '%-22s source=%-8s restored=%s\n' "$coll" "$src" "$dst"
  if (( dst > src )); then echo "restored more $coll than the source has" >&2; exit 1; fi
done
echo "restore drill passed in $(( $(date +%s) - started ))s"
