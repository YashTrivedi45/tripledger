#!/usr/bin/env bash
# Restores a backup archive made by backup.sh into a database, then verifies the ledger.
#
#   MONGODB_URI=… ARCHIVE=backups/tripledger-….archive.gz TARGET_DB=tripledger_restore infra/ops/restore.sh
#
# Restores into TARGET_DB (default tripledger_restore), never over the live database unless TARGET_DB is set to it
# explicitly AND CONFIRM_OVERWRITE=yes: financial records are never silently overwritten. The incident runbook
# (docs/runbooks/restore.md) describes switching the API to the restored database instead of overwriting.
set -euo pipefail

: "${MONGODB_URI:?set MONGODB_URI}"
: "${ARCHIVE:?set ARCHIVE to a backup.sh archive}"
SOURCE_DB="${SOURCE_DB:-tripledger}"
TARGET_DB="${TARGET_DB:-tripledger_restore}"
here="$(cd "$(dirname "$0")" && pwd)"

if [[ -f "$ARCHIVE.sha256" ]]; then
  (cd "$(dirname "$ARCHIVE")" && sha256sum -c "$(basename "$ARCHIVE").sha256")
fi

if [[ "$TARGET_DB" == "$SOURCE_DB" && "${CONFIRM_OVERWRITE:-}" != "yes" ]]; then
  echo "refusing to restore over $SOURCE_DB; set CONFIRM_OVERWRITE=yes if that is really intended" >&2
  exit 2
fi

existing="$(mongosh "$MONGODB_URI" --quiet --eval "db.getSiblingDB('$TARGET_DB').getCollectionNames().length")"
if [[ "$existing" != "0" && "${CONFIRM_OVERWRITE:-}" != "yes" ]]; then
  echo "$TARGET_DB already has collections; choose an empty TARGET_DB (or CONFIRM_OVERWRITE=yes)" >&2
  exit 2
fi

mongorestore --uri="$MONGODB_URI" --archive="$ARCHIVE" --gzip \
  --nsFrom="$SOURCE_DB.*" --nsTo="$TARGET_DB.*" --drop --quiet

echo "restored $ARCHIVE into $TARGET_DB; verifying the ledger…"
mongosh "$MONGODB_URI" --quiet --eval "const DB_NAME='$TARGET_DB';" "$here/verify-ledger.js"
