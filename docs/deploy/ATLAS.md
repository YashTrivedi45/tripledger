# MongoDB Atlas setup

TripLedger needs a **replica set** (multi-document transactions); every Atlas cluster is one.

## Cluster

- Tier: M10 or above for production (backups with point-in-time restore, private networking, metrics). M0/M2 are fine
  for a demo but have no PITR.
- Region: close to the API hosts (e.g. `ap-south-1` Mumbai for Indian users, which also keeps data in India).
- MongoDB 8.0. Encryption at rest is on by default; TLS is mandatory.

## Network access

Allow only the API hosts' egress IPs (or use VPC peering / Private Endpoint). Never `0.0.0.0/0`.

## Roles and users (least privilege)

The API must not be able to delete financial records or drop collections. Create the custom role with the Atlas CLI
(equivalent of [`infra/ops/mongo-roles.js`](../../infra/ops/mongo-roles.js), which does the same on self-managed
MongoDB):

```bash
atlas customDbRoles create tripledgerApi \
  --privilege 'FIND@tripledger,INSERT@tripledger,UPDATE@tripledger,CREATE_INDEX@tripledger,LIST_INDEXES@tripledger,LIST_COLLECTIONS@tripledger,CREATE_COLLECTION@tripledger,COLL_STATS@tripledger,DB_STATS@tripledger' \
  --privilege 'REMOVE@tripledger.devices,REMOVE@tripledger.notifications,REMOVE@tripledger.member_upi_ids,REMOVE@tripledger.idempotency_keys'

atlas dbusers create --username tripledger-api --role tripledgerApi --scope <cluster-name>   # prompts for a password
atlas dbusers create --username tripledger-backup --role backup@admin --scope <cluster-name>
```

| User | Role | Used by |
|---|---|---|
| `tripledger-api` | `tripledgerApi` | the API (`MONGODB_URI`) |
| `tripledger-backup` | built-in `backup` | `infra/ops/backup.sh` |
| people | `tripledgerReadOnly` or Atlas UI access, time-limited | support, investigations |

Why each deletable collection is deletable is documented in `mongo-roles.js`. Ledger, expenses, contributions,
payments, settlements, chat and the audit log are insert/update only for the API. Verified in Phase 10: with this
role the API passes the load test and account deletion, and a `deleteOne` on `financial_ledger` or `drop` on
`audit_logs` is refused.

## Backups

1. **Atlas Cloud Backup** (primary): enable continuous backup with point-in-time restore. Suggested policy: snapshots
   every 6 h kept 7 days, daily kept 35 days, monthly kept 12 months; PITR window 7 days.
2. **Independent copy** (secondary, protects against account-level loss): nightly
   `infra/ops/backup.sh` from a machine outside Atlas, as `tripledger-backup`, to an encrypted bucket in another
   account with object lock / versioning. Retention 35 days.
3. **Monthly restore drill**: `infra/ops/restore-drill.sh` (backup → restore into a scratch database → ledger check
   → counts → drop). Record the date and duration in the checklist. Procedure: [restore runbook](../runbooks/restore.md).

Targets: RPO ≤ 1 minute with PITR (≤ 24 h with only the independent copy); RTO ≤ 2 hours.

## Monitoring and audit

- Atlas alerts: replica set elections, disk > 80%, connections > 80% of limit, query targeting, backup failures.
- Enable **Database Auditing** for authentication failures and user/role changes.
- Grant people access through Atlas with MFA; no shared database passwords.
