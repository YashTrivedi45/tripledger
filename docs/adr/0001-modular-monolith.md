# ADR 0001 — Modular monolith first

- Status: Accepted (2026-12-15)
- Context: The brief lists 12 candidate microservices. Expenses, common fund, ledger and settlement must change atomically (an expense confirmation writes the expense, its splits, a ledger journal, an audit entry and an outbox event). Splitting them across services would require distributed transactions or sagas over money.
- Decision: One Quarkus deployable (`backend/app`) composed of Maven modules per bounded context (`identity`, `group`, `chat`, `ai`, `finance`, `payment`, `notification`, `export`, `file`) plus a shared kernel (`platform`). Each module is layered `api` / `application` / `domain` / `infrastructure`. Boundaries are enforced by ArchUnit (`backend/architecture-tests`). Cross-module side effects go through a transactional outbox.
- Consequences: Simple deployment and local development; strong consistency for money. Modules other than `finance` can be extracted later by replacing in-process calls with HTTP/messaging behind the same application interfaces. `finance` stays one unit.
