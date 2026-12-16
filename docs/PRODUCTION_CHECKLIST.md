# TripLedger — Production readiness checklist (Phase 10 exit)

Phase 10's exit criterion is this checklist **signed off by the owner**.

Legend: ✅ done and verified in Phase 10 · 🟡 done in the repository, needs the owner's accounts or devices to finish ·
⬜ owner action before launch · ⚠️ accepted risk / known limitation (decide)

## 1. Financial correctness

| | Item | Evidence |
|---|---|---|
| ✅ | Money is `BigDecimal` end to end (API strings, Decimal128 in MongoDB, decimal.js in the app) | Phases 5–9; property tests |
| ✅ | Double-entry, append-only ledger; corrections only by reversal; invariant checked on every posting | `LedgerPoster`, ADR 0002 |
| ✅ | The LLM can only propose; a person confirms; the ledger is written only by `LedgerPoster` | Phase 6 tests, ArchUnit rules |
| ✅ | Payments are confirmed by the receiver; no fake verification; no PIN/OTP/bank credentials anywhere | Phase 8, SECURITY_REVIEW §6 |
| ✅ | Every confirmed financial transaction is audited, with the request id | `AuditWriter`, `OperationsApiTest` |
| ✅ | Nightly reconciliation of every group, with metric, audit entry and health detail | `LedgerIntegrityCheck`, `OperationsApiTest` |
| ✅ | The database refuses deletes on financial and audit records for the API user | Auth-enabled drill (SECURITY_REVIEW F7) |
| ✅ | Concurrent postings to one group land once each, sequence without gaps, ledger reconciles | `ConcurrentPostingTest`; load test (234–718 postings per run, all reconciled) |
| ✅ | Independent database-level ledger verifier | `infra/ops/verify-ledger.js` (catches a corrupted projection) |

## 2. Security and privacy

| | Item | Evidence |
|---|---|---|
| ✅ | Security review written; 11 findings fixed | [SECURITY_REVIEW.md](SECURITY_REVIEW.md) |
| ✅ | Security headers, HSTS, `/q/*` off the public port, trusted-proxy client IPs | `SecurityHeadersTest`; prod container + proxy checks |
| ✅ | Account deletion (DPDP erasure) in API and app | `AccountDeletionApiTest`; Profile → Delete account |
| ✅ | Dependabot + CI gate on high/critical npm advisories | `.github/dependabot.yml`, `mobile.yml` |
| ✅ | Container: distroless, non-root, read-only root filesystem, no capabilities | `Dockerfile.prod`, compose file |
| ✅ | Release app builds refuse non-HTTPS API URLs | `env.test.ts` |
| 🟡 | Privacy policy drafted from what the app really does | [PRIVACY_POLICY.md](PRIVACY_POLICY.md): fill in the [brackets], legal review, publish at a URL |
| ⬜ | Independent penetration test | SECURITY_REVIEW §5 |
| ⬜ | Store privacy forms (Play Data safety, App Store privacy labels) | from the privacy policy |
| ⚠️ | 15-minute access-token window after account deletion | SECURITY_REVIEW §4.1 |
| ⚠️ | A deleted user's trip records stay under their former name | SECURITY_REVIEW §4.2: keep or anonymise the name? |
| ⚠️ | 20 moderate npm advisories in Expo build tooling (0 high/critical) | SECURITY_REVIEW §4.3 |

## 3. Reliability, offline and performance

| | Item | Evidence |
|---|---|---|
| ✅ | App opens offline (cached profile + persisted query cache, 7 days, cleared on sign-out) | `session.test.ts`, `offlineCache.test.ts` |
| ✅ | Offline expenses and contributions queue with their original idempotency keys and show "Waiting to sync"; refused ones can be retried or discarded; confirmations need a connection | `outbox.test.ts` (8 tests) |
| ✅ | Offline banner on every screen | `OfflineBanner` |
| ✅ | Transaction retries back off; same-group writes queue per instance | SECURITY_REVIEW F8 |
| ✅ | Load test: 100-member trip, 4 writers + 20 readers for 60 s: 0 errors, writes p95 624 ms, balances p95 344 ms, settlement for 100 members p95 9 ms, ledger reconciles | [PHASE-10.md](phases/PHASE-10.md) §4 |
| ⚠️ | Expense register returns up to 500 expenses with all shares (large for 100-member trips); dashboard recomputes per request | Follow-ups in PHASE-10 §6 |
| ⚠️ | Chat history not cached for offline reading | SECURITY_REVIEW §4.5 |

## 4. Observability

| | Item | Evidence |
|---|---|---|
| ✅ | Liveness, readiness (MongoDB), dependency group (object storage) | `OperationsApiTest`, prod container |
| ✅ | Prometheus metrics: HTTP (group ids templated out), ledger postings, outbox, exports, push, AI tokens, integrity | `OperationsApiTest` |
| ✅ | JSON logs with request id; `X-Request-Id` echoed; request id in audit entries | `OperationsApiTest` |
| ⬜ | Monitoring connected to `:9000/q/metrics` and the alert rules created | [DEPLOYMENT.md](deploy/DEPLOYMENT.md) §6 |

## 5. Deployment and operations

| | Item | Evidence |
|---|---|---|
| ✅ | Production image builds in CI; release workflow publishes to GHCR with SBOM and provenance on version tags | `backend.yml`, `release-image.yml` |
| ✅ | Prod profile verified in the image: management port, headers, `kid`, read-only filesystem | PHASE-10 §3 |
| ✅ | Single-host compose with TLS proxy, verified locally (HTTPS, redirect, `/q/*` hidden, rate limit not spoofable) | `infra/deploy/` |
| ✅ | Least-privilege MongoDB roles (script + Atlas CLI) | `infra/ops/mongo-roles.js`, [ATLAS.md](deploy/ATLAS.md) |
| ✅ | Backup, restore (refuses to overwrite live data) and restore drill with ledger verification | `infra/ops/*.sh`; drill passed (16 s) |
| ✅ | Runbooks: incident, ledger reconciliation, outbox, exports, restore, key rotation | [runbooks/](runbooks/README.md) |
| ✅ | EAS build profiles; API URL per EAS environment, not in the repository | `mobile/eas.json`, DEPLOYMENT §4 |
| ⬜ | Atlas cluster (M10+, Mumbai), network access, roles and users, Cloud Backup with PITR | ATLAS.md |
| ⬜ | Object storage bucket and key; DNS; JWT key in a secret manager; `api.env` on the host | DEPLOYMENT §1–2 |
| 🟡 | `eas init` (EAS project id: needed for real-device push), store accounts, first preview build on phones | DEPLOYMENT §4 |
| ⬜ | First restore drill on the real cluster | `restore-drill.sh` |

## 6. Carried over from earlier phases

| | Item |
|---|---|
| 🟡 | Real-device push notifications (needs the EAS project id) — Phase 8 |
| 🟡 | Assistant evaluation with a real Anthropic key (`assistant-eval.yml`) — Phase 6 |
| 🟡 | Excel export opened in Excel / Google Sheets and on phones — Phase 9 |
| ⬜ | Phase 8b (payment provider/webhooks, MCP server): business/legal decision |

## Drill log

| Date | Drill | Result |
|---|---|---|
| 2026-12-16 | Restore drill (local replica set, 2,797 journals) | Passed, 16 s, 0 ledger problems |
| 2026-12-16 | Least-privilege role (auth-enabled replica set) | Passed: API fully functional; ledger delete / audit drop refused |

## Sign-off

| Role | Name | Date | Decision |
|---|---|---|---|
| Owner | | | ☐ Approved for launch ☐ Approved for limited beta ☐ Changes needed |

Decisions requested from the owner: §2 ⚠️ items (deleted users' names in trip records), §3 ⚠️ follow-ups (before or
after launch), and Phase 8b.
