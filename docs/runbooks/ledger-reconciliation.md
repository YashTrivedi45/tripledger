# Ledger does not reconcile

**Alert**: `tripledger_ledger_unreconciled_groups > 0` (nightly check, 02:30 Asia/Kolkata), or a user reports
balances that do not add up.

What "reconciles" means: every journal balances; the balance projection equals the journals; Σ member balances = fund
cash; the expense/contribution registers agree with the journals. Posting enforces this on every write, so a failure
means something changed data outside the posting path (manual database edit, restore of a partial backup, a bug).

## Steps

1. **Freeze, don't fix.** Nothing is lost: journals are the source of truth and append-only.
2. Find the groups: the nightly run writes an audit entry `LEDGER_RECONCILIATION_FAILED` (actor SYSTEM) per group with
   `ledgerSeq`, `journalsBalance` and `projectionMatches`, and logs `Ledger integrity: group <id> does not reconcile`.
   `GET /q/health/live` shows the last run's counts.
3. Independent check from the database (read-only):
   ```bash
   mongosh "$READONLY_URI" --quiet infra/ops/verify-ledger.js
   ```
   It names each failing group and what differs (unbalanced journal, sequence gap, member or fund projection).
4. Ask an admin of the group (or check `GET /api/v1/groups/{id}/reconciliation` with an admin session) for the app's
   view; the admin overview on the dashboard shows the same figures.
5. Decide by cause:
   - **Projection differs, journals balance** (`projectionMatches: false`, `journalsBalance: true`): the projection
     can be rebuilt from journals. This is a code change with review (a one-off job that recomputes
     `finance_balances` from `financial_ledger` for that group, writing an audit entry). Do not hand-edit the
     projection.
   - **A journal does not balance or the sequence has a gap**: data was altered or lost. Compare with the last good
     backup (`restore.md`, restore into a scratch database, run `verify-ledger.js` there) to find what changed and
     when; check Atlas audit logs for manual writes. Escalate; this is a security incident.
6. Until fixed, exports for that group fail with `ledger-does-not-reconcile` (by design: a wrong workbook is worse
   than none). Tell the group admin.
7. After the fix: run `verify-ledger.js` again; the next nightly run clears the gauge.
