#!/usr/bin/env bash
# Logical backup of the TripLedger database: one compressed, checksummed archive.
# mongodump reads collection by collection, so writes during the dump can land in some collections and not others;
# the ledger check after a restore (verify-ledger.js) catches any such tear. Atlas snapshots are fully consistent.
#
#   MONGODB_URI='mongodb+srv://backup-user:…@cluster/…' BACKUP_DIR=/backups infra/ops/backup.sh
#
# On MongoDB Atlas, continuous cloud backup with point-in-time restore is the primary backup (see
# docs/deploy/ATLAS.md); this script is the independent second copy, kept outside Atlas. Run it as a user with
# the built-in "backup" role only. The archive contains personal data and financial records: store it encrypted,
# with restricted access, and delete it when the retention period ends.
set -euo pipefail

: "${MONGODB_URI:?set MONGODB_URI (a user with the backup role)}"
BACKUP_DIR="${BACKUP_DIR:-./backups}"
DB="${MONGODB_DATABASE:-tripledger}"
RETENTION_DAYS="${RETENTION_DAYS:-35}"

mkdir -p "$BACKUP_DIR"
stamp="$(date -u +%Y%m%dT%H%M%SZ)"
out="$BACKUP_DIR/tripledger-$stamp.archive.gz"
tmp="$out.partial"

mongodump --uri="$MONGODB_URI" --db="$DB" --archive="$tmp" --gzip --readPreference=secondaryPreferred --quiet
mv "$tmp" "$out"
sha256sum "$out" > "$out.sha256"

# Old local archives only; remote copies follow the storage bucket's own lifecycle rules.
find "$BACKUP_DIR" -name 'tripledger-*.archive.gz*' -mtime +"$RETENTION_DAYS" -delete

echo "backup written: $out ($(du -h "$out" | cut -f1))"
