# Outbox stuck or failing

The outbox delivers side effects after a transaction commits: chat system messages, realtime events, notifications,
push. Money is never moved by the outbox (the ledger is written in the request's own transaction), so a stuck outbox
delays messages, not balances.

**Alerts**: `tripledger_outbox_oldest_pending_seconds > 600`, `tripledger_outbox_failed > 0`.
Counters: `tripledger_outbox_handled_total{type,result=done|retry|failed}`.

## Steps

1. Is the dispatcher running? Logs: `Outbox drain failed` (database problem) or `Outbox event … failed (attempt n)`
   (a handler problem). Each event retries with exponential backoff (2 s base) and is parked as `FAILED` after 10
   attempts.
2. Look at what is stuck (read-only):
   ```js
   db.outbox_events.aggregate([{ $match: { status: { $in: ['PENDING', 'PROCESSING', 'FAILED'] } } },
     { $group: { _id: { type: '$type', status: '$status' }, n: { $sum: 1 }, oldest: { $min: '$createdAt' } } }])
   db.outbox_events.find({ status: 'FAILED' }, { type: 1, attempts: 1, lastError: 1, createdAt: 1 }).limit(20)
   ```
3. Fix the cause (e.g. Expo push outage, a bug in one handler: deploy the fix).
4. Re-queue parked events once the cause is fixed. This only re-runs side effects (messages, notifications) whose
   handlers are idempotent:
   ```js
   db.outbox_events.updateMany({ status: 'FAILED', type: '<type>' },
     { $set: { status: 'PENDING', availableAt: new Date(), attempts: 0 } })
   ```
   Note the count and the time in the incident record.
5. `PROCESSING` events with an expired lease are picked up again automatically (an instance died mid-delivery).
