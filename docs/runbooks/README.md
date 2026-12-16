# Runbooks

| Runbook | When |
|---|---|
| [incident.md](incident.md) | Anything user-facing is broken; start here |
| [ledger-reconciliation.md](ledger-reconciliation.md) | `tripledger_ledger_unreconciled_groups > 0`, or a user reports wrong balances |
| [outbox.md](outbox.md) | Chat events, notifications or push lag; outbox alerts |
| [export-failures.md](export-failures.md) | Excel exports failing |
| [restore.md](restore.md) | Data loss or corruption; monthly restore drill |
| [key-rotation.md](key-rotation.md) | Scheduled or emergency rotation of the JWT signing key and other secrets |

Ground rules for every runbook:

- **Never edit or delete ledger, expense, contribution, payment, settlement or audit documents by hand.** Money is
  corrected only through the app (reversal, correction), which writes journals and audit entries. The API's database
  user cannot delete them anyway; an administrator account can, so it is used read-only during incidents.
- Write what you did, with times and request ids, in the incident record.
- Never paste tokens, passwords or users' personal data into chat tools or tickets; use ids.
