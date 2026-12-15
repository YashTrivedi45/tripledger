# ADR 0002 — Append-only double-entry ledger with a custodian-held common fund

- Status: Accepted (2026-12-15)
- Context: Balances must be reproducible, auditable and never silently overwritten. The common fund is physically held by the group admin (custodian). Leftover fund money is netted into the final settlement.
- Decision: Two account types per group, `MEMBER:{id}` and `FUND_CASH`. Every confirmed event posts one balanced journal (one MongoDB document with embedded lines). Corrections are reversal journals. Invariant: Σ member net balances = fund balance. Settlement treats the fund as a debtor paying out first (executed by the custodian), then greedy member-to-member transfers. Full rules: `docs/ARCHITECTURE.md` §4.
- Consequences: Totals, settlement and Excel exports are projections of the ledger and can be recomputed at any time. Requires MongoDB multi-document transactions (replica set), checked at startup by `ReplicaSetGuard`.
