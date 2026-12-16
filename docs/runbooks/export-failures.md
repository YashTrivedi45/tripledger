# Excel exports failing

Exports run in the background; the job records why it failed, the user sees a message, and
`tripledger_exports_total{result="failed",reason=…}` counts them.

| reason | Meaning | Action |
|---|---|---|
| `ledger-busy` | The ledger changed while the workbook was being built (a confirmation landed) | None; the user retries. Frequent → check the group's activity |
| `ledger-does-not-reconcile` | The group's ledger fails reconciliation; a workbook would be wrong | [ledger-reconciliation.md](ledger-reconciliation.md) |
| `reconciliation-mismatch` | The rendered workbook's totals differ from the ledger (a bug in the exporter) | Escalate to engineering with the job id; the details list each mismatch |
| `requester-not-admin` | The requester lost admin rights before the job ran | None |
| `gave-up` | The job stayed in progress too long (an instance died, or storage hung) | Check object storage health; the user retries |
| storage errors (503) | Object storage unreachable or misconfigured | `GET :9000/q/health/group/dependencies`; check `S3_*` settings and bucket permissions |

Each failure also writes an audit entry with the reason. Exports are limited per group per hour; a burst of
`429` answers is the limit, not a failure.
