# Restore from backup

Backups: Atlas continuous backup with point-in-time restore (primary) and nightly `infra/ops/backup.sh` archives
(independent copy). See [docs/deploy/ATLAS.md](../deploy/ATLAS.md#backups).

**Never restore over the live database without a decision recorded in the incident.** Restoring the past erases
everything written since, including real payments recorded by users; prefer restoring next to it and comparing.

## A. Investigate (most incidents)

Restore into a separate database or cluster and compare:

```bash
# Atlas: restore a snapshot or point in time to a NEW cluster (Atlas UI → Backup → Restore → choose cluster), or:
MONGODB_URI=… ARCHIVE=backups/tripledger-YYYYMMDDTHHMMSSZ.archive.gz TARGET_DB=tripledger_restore infra/ops/restore.sh
```

`restore.sh` checks the archive's checksum, refuses to write into a non-empty database or the live one, restores, and
runs `verify-ledger.js` on the result.

## B. Recover from data loss

1. Stop writes: scale the API to zero (or stop the `api` service). Users see "server unavailable"; the app keeps
   unsent expenses in its outbox and sends them later.
2. Restore to a new cluster at the chosen point in time (Atlas PITR), or `restore.sh` into an empty database.
3. Verify: `mongosh "$NEW_URI" --quiet infra/ops/verify-ledger.js` must report 0 problems.
4. Point the API at it (`MONGODB_URI`/`MONGODB_DATABASE`) and start it. Indexes are created at start.
5. Tell users which time window was lost; records they made in it must be entered again.

## C. Monthly drill

```bash
MONGODB_URI=… infra/ops/restore-drill.sh
```

Backs up, restores into a scratch database, verifies the ledger, compares document counts, drops the scratch
database. Record date, duration and result in `docs/PRODUCTION_CHECKLIST.md` (drill log). Phase 10 run: 16 s for
2,797 journals, 0 problems.
