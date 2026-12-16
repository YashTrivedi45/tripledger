# Phase 10 — Production readiness: report

Scope (ARCHITECTURE §13): offline outbox hardening, security review, load tests, observability, backups, deployment
(container + Atlas + EAS builds), runbooks, privacy policy. **Exit criterion: [PRODUCTION_CHECKLIST.md](../PRODUCTION_CHECKLIST.md)
signed off by the owner.**

Main results:

- The app works offline. It opens from saved data, and expenses and fund contributions recorded offline wait in an
  outbox with their original idempotency keys, so a retry can never record money twice.
- Observability: health checks, business metrics, request ids from the API through the logs into the audit trail,
  and a nightly reconciliation of every group's ledger.
- Security review with 11 fixes ([SECURITY_REVIEW.md](../SECURITY_REVIEW.md)). Among them:
  - account deletion for the DPDP right to erasure;
  - a database role that cannot delete financial records;
  - client IPs taken from trusted proxies only;
  - a hardened container.
- The load test found that writes into one busy group collapsed into a retry storm. Fixed (see §4); throughput up
  about 2.5×, and the ledger reconciled after every run.
- Deployment: release image workflow, single-host compose with TLS, Atlas guide.
- Backups: backup and restore scripts, plus a restore drill that verifies the ledger.
- Mobile releases: EAS profiles.
- Documentation: six runbooks, a privacy policy draft and the readiness checklist.

## 1. What was built

### Offline (mobile)

- **Persisted query cache**:
  - TanStack Query persisted to AsyncStorage, kept 7 days (`gcTime` ≥ `maxAge`).
  - The cache is busted by app version.
  - Short-lived or sensitive queries are never saved: previews, UPI links, receipt views, exports, invite codes and
    the audit log.
  - The whole cache is cleared whenever the session ends.
- **Opens offline**:
  - The signed-in user's profile is saved next to the refresh token in SecureStore.
  - If the server is unreachable at launch, the app opens signed in on its saved data, without an access token.
  - The first request once online refreshes the token (single-flight).
  - A rejected refresh token still signs out.
- **Online status**:
  - NetInfo drives TanStack's `onlineManager`.
  - A `useIsOnline` hook, and an offline banner on every screen.
- **Financial outbox** (`src/features/offline/`): pure logic with injected dependencies, persisted per user.
  - Covers new expenses and fund contributions. The forms queue when offline, or when the request fails with a
    network error or timeout.
  - Each item keeps the form's `clientRef` and `Idempotency-Key`.
  - Flushed in order, one at a time, single-flight: on reconnect, on app foreground, every 30 s, and from the list's
    "Send now" button.
  - Network errors and timeouts: stop and keep the item.
  - 5xx, 429 and lost responses: exponential backoff (5 s up to 5 min).
  - Any other refusal: the item is marked failed with the server's message. The user can retry or discard it.
  - On sync, the group's finance queries are refetched.
  - A "Waiting to sync" card appears on the Expenses and Fund screens.
  - Corrections and confirmations need a connection, and so do payments.
- **Sign-out** warns when queued items would be lost.
- **Profile → Delete account**: checks blockers, asks for the password and confirms, then erases the outbox and
  signs out.
- **Release builds** refuse a non-HTTPS API URL.

### Observability (backend)

- Request id filter (`X-Request-Id`, validated or generated), in the logs (MDC) and in every audit entry.
- Micrometer/Prometheus metrics. HTTP metrics use templated paths (no group ids). Plus:
  - `tripledger_ledger_postings_total{type}` (counted after commit);
  - outbox pending, oldest and failed gauges, and handled counters;
  - `tripledger_exports_total{result,reason}`;
  - `tripledger_push_messages_total{result}`;
  - `tripledger_ai_extractions_total{status}` and `tripledger_ai_tokens_total{kind}`;
  - `tripledger_ledger_unreconciled_groups`.
- `LedgerIntegrityCheck`:
  - runs nightly (02:30 Asia/Kolkata, configurable) and reconciles every group;
  - a failure gives a `LEDGER_RECONCILIATION_FAILED` audit entry (system actor), an error log and the gauge;
  - the last run shows in liveness details.
- Health:
  - readiness = MongoDB;
  - `dependencies` group = object storage (it does not take the API out of rotation);
  - liveness carries the ledger check.

### Security (backend + CI)

Details in [SECURITY_REVIEW.md](../SECURITY_REVIEW.md).

- Security headers; HSTS in prod.
- Prod management interface on port 9000.
- Prod trusted-proxy forwarding (`TRUSTED_PROXIES`).
- Account deletion (`GET /me/deletion-check`, `POST /me/delete`), through `AccountDeletionParticipant`s in the group,
  payment and notification modules:
  - personal data is erased, sessions revoked, memberships detached to placeholders;
  - blocked while the user is a group's only admin or the custodian of a live fund.
- Optional JWT `kid`.
- Dependabot, and an npm audit gate in CI.

### Transactions under contention (platform)

- `@MongoTransactional` now runs its own retry loop instead of the driver's `withTransaction`. It applies the same
  rules (retry on `TransientTransactionError`, re-commit on `UnknownTransactionCommitResult`), with jittered
  exponential backoff of 5–250 ms and a 20 s budget.
- Methods whose argument implements the new `GroupScoped` (`MemberContext` does) take a per-group lock (striped, fair,
  10 s max wait) before the transaction starts. Same-group writes on an instance therefore queue instead of aborting
  each other.
- MongoDB still detects every conflict, including those with other instances; correctness never depends on the lock.

### Deployment, backups, load test

- `Dockerfile.prod`:
  - distroless Microsoft Build of OpenJDK 21 base;
  - uid 65532 and a read-only root filesystem;
  - JVM heap at 75% of the container limit.
- `release-image.yml`: on a `v*.*.*` tag it runs the tests, publishes to GHCR and attaches an SBOM and provenance.
- `backend.yml`: CI builds the prod image.
- `infra/deploy/`:
  - compose file with a Caddy TLS proxy that hides `/q/*` and replaces `X-Forwarded-For`;
  - `api.env.example`.
- `infra/ops/`:
  - `backup.sh`, `restore.sh` (refuses to overwrite live data) and `restore-drill.sh`;
  - `verify-ledger.js`, a database-level ledger check independent of the app;
  - `mongo-roles.js`, the least-privilege roles.
- `loadtest/trip-load.js` (k6).
- `mobile/eas.json`: development, preview and production profiles. The API URL comes from the EAS environment.
- Documentation: [deploy/DEPLOYMENT.md](../deploy/DEPLOYMENT.md), [deploy/ATLAS.md](../deploy/ATLAS.md),
  [runbooks/](../runbooks/README.md), [PRIVACY_POLICY.md](../PRIVACY_POLICY.md) and
  [PRODUCTION_CHECKLIST.md](../PRODUCTION_CHECKLIST.md).

## 2. Files

**Backend (new)**

- platform:
  - `ops/RequestIdFilter`
  - `outbox/OutboxMetrics`
  - `mongo/GroupScoped`, `mongo/GroupWriteLocks`
- finance: `LedgerIntegrityCheck`
- identity: `AccountService`, `AccountDeletionParticipant`
- group: `GroupAccountDeletion`
- payment: `PaymentAccountDeletion`
- notification: `NotificationAccountDeletion`
- app:
  - `ops/ObjectStorageHealthCheck`, `ops/LedgerIntegrityHealthCheck`
  - `src/main/docker/Dockerfile.prod`
- Tests:
  - `ops/OperationsApiTest` (4)
  - `ops/SecurityHeadersTest` (2)
  - `identity/AccountDeletionApiTest` (2)
  - `finance/ConcurrentPostingTest` (1)

**Backend (changed)**

- platform:
  - `pom.xml` (micrometer)
  - `AuditWriter` (request id)
  - `MongoTx` (`deleteMany`)
  - `MongoTransactionInterceptor`, `MongoTransactional` (retry loop, backoff, group locks)
  - `OutboxDispatcher` (metrics)
- `LedgerPoster` (metric)
- `LedgerRepository` and its Mongo implementation (`groupIdsWithLedger`)
- `GroupAccessService` (`MemberContext implements GroupScoped`)
- `MemberRepository` and its Mongo implementation (`findAllByUser`)
- `User` (`DELETED`), `ProfileService`, `MeResource`, `JwtAccessTokenIssuer` (`kid`)
- notification repositories (`deleteAllForUser`), `PushDispatcher` (metrics)
- `ExportService`, `ExtractionEngine` (metrics)
- `ObjectStore` / `S3ObjectStore` (`ping`)
- `application.properties` (integrity schedule, metrics templating, headers, proxy, management port, key id)

**Mobile**

- New:
  - `src/features/offline/`: `outbox.ts`, `storage.ts`, `index.ts`, `network.ts`, `OutboxBridge.tsx`,
    `OfflineBanner.tsx`, `PendingSyncList.tsx`
  - `eas.json`
  - tests `outbox.test.ts` (8), `offlineCache.test.ts` (2)
- Changed:
  - `AppProviders.tsx` (persistence, online manager, clear on sign-out)
  - `session.ts`, `tokenStorage.ts` (offline launch, cached profile, `forgetDeletedAccount`)
  - `env.ts` (HTTPS in release)
  - `Screen.tsx` (banner)
  - `_layout.tsx` (`OutboxBridge`)
  - the expense form, expenses list and fund screen (queueing, pending list)
  - `profile.tsx` (sign-out warning, account deletion), `api/profile.ts`
  - `jest.setup.ts` (NetInfo and AsyncStorage mocks)
  - `session.test.ts` (+1), `env.test.ts` (+1)
  - `package.json` (`@react-native-community/netinfo`)

**Repository**

- `.github/dependabot.yml`
- `.github/workflows/release-image.yml`
- `backend.yml` (image build), `mobile.yml` (npm audit)
- `.gitignore` (deploy secrets, backups)
- `infra/deploy/*`, `infra/ops/*`, `loadtest/trip-load.js`
- docs: `SECURITY_REVIEW.md`, `PRIVACY_POLICY.md`, `PRODUCTION_CHECKLIST.md`, `deploy/*`, `runbooks/*`, this file,
  and the ARCHITECTURE status line

## 3. Tests run

**Backend**

`./mvnw -B -o spotless:check verify` passed with every test green:

| Suite | Tests |
|---|---|
| Platform | 10 |
| Identity | 9 |
| Group | 5 |
| Finance | 15 |
| Chat | 3 |
| AI | 20 |
| File | 2 |
| Payment | 3 |
| Notification | 1 |
| Export | 5 |
| App (API) | 104 |
| ArchUnit | 8 |

`ConcurrentPostingTest` was added afterwards and passes on its own: 24 simultaneous postings, sequence 1..24,
reconciled. CI runs it with the rest.

**Mobile**

- `npm run check` (typecheck, lint, format, Jest with coverage): 19 suites, **127 tests**, all passed.
- Outbox 8 tests, offline cache 2, offline session restore 1, HTTPS env 1.
- `expo export` for Android builds the bundle.

**Production image** (`docker run --read-only`, prod profile, against a replica set):

- readiness UP;
- `/q/health` and `/q/metrics` return 404 on 8080 and 200 on 9000;
- tokens carry `kid`;
- every security header present;
- runs as 65532;
- no errors in the logs.

**Deployed stack** (compose with Caddy, locally):

- HTTPS 200;
- HTTP redirects to HTTPS (308);
- `/q/health` is 404 through the proxy;
- the management port is reachable on localhost only;
- 55 failed logins with forged `X-Forwarded-For` → 50×401 then 429, so the per-IP limit holds.

**Least-privilege role** (MongoDB replica set with `--auth`):

- the API ran as `tripledgerApi`;
- the load test, device registration and account deletion (which removes devices) all succeeded, with 0 errors;
- `deleteOne` on `financial_ledger` and `drop` on `audit_logs` were refused (Unauthorized).

**Backups**:

- the restore drill passed: 8.7 MB archive, 2,797 journals, `verify-ledger.js` 0 problems, matching counts, 16 s;
- `verify-ledger.js` detects a corrupted fund projection;
- `restore.sh` refuses to restore over the live database.

## 4. Load test results

Setup:

- `loadtest/trip-load.js` with k6 (built from source via the Go module proxy).
- One trip with 100 members (the admin plus 99 without the app).
- Writers post equal-split expenses from random payers (paise remainders across 100 people) and confirm them when
  needed.
- Readers alternate balances, the expense register and the group dashboard.
- At the end: 10 settlement generations and a reconciliation check.
- Single machine with 4 cores shared by k6, MongoDB and the API (one instance, prod image).

| Run (60 s) | Postings/s | Write p95 | Balances p95 | Register p95 | Dashboard p95 | Settlement (100 members) p95 | Errors | Ledger |
|---|---|---|---|---|---|---|---|---|
| Before fix, 10 writers + 20 readers | 3.8 | 8.57 s | — | — | — | 24 ms | 0 | reconciles |
| Backoff only, 10 + 20 | 3.9 | 10.25 s | — | — | — | 23 ms | 0 | reconciles |
| **Backoff + group queue, 4 + 20 (default)** | **8.6** | **624 ms** | 344 ms | 309 ms | 1.41 s | **9 ms** | 0 | reconciles |
| Backoff + group queue, 10 + 20 (stress) | 11.8 | 1.17 s | 377 ms | 316 ms | 1.99 s | 8 ms | 0 | reconciles |

Notes on the results:

- A single writer alone does 24 postings/s at 40 ms.
- Settlement for 100 members is far inside the < 100 ms target.
- For scale, a real trip produces a few postings per minute.
- Set SLOs (thresholds in the script): write p95 < 800 ms, balances < 500 ms, dashboard < 1.5 s, register < 3 s,
  settlement < 500 ms, error rate < 1%.
- The default profile met all of these except balances in a 60 s run, at 344 ms against an earlier 300 ms target
  (now 500 ms). Under CPU saturation on this shared machine the dashboard reached 1.41 s.

## 5. Deviations from the plan

- **Chat history is not cached offline** (planned: the last 200 messages per group). Everything financial is cached.
  Unsent chat messages were already kept on the phone since Phase 4. Listed as a follow-up.
- **The ledger hash chain** (optional in §11) is not built. The database role, the nightly check and
  `verify-ledger.js` cover tampering by the application; a hash chain would add proof against a database
  administrator.
- **Base image**: distroless Microsoft Build of OpenJDK instead of the Red Hat UBI image Quarkus generates. The UBI
  registry is not reachable from this environment, and distroless has a smaller attack surface. Both are
  OpenJDK 21; `BASE_IMAGE` is a build argument.
- **Transaction runner**: `@MongoTransactional` no longer uses the driver's `withTransaction`, because it has no
  backoff (driver 5.6.4). Same semantics, documented in the class.
- **Load test scale**: run on one shared 4-core machine, not a staging cluster. The numbers are relative evidence,
  not capacity planning. Repeat on staging with 2 API instances before launch.

## 6. Remaining (owner actions and follow-ups)

**Needs the owner's accounts or decisions.** Everything is listed in the checklist:

- Atlas cluster, bucket, DNS, secrets; first deploy.
- `eas init` and the first preview build on phones (this also finishes real-device push from Phase 8).
- Fill in, legally review and publish the privacy policy; store privacy forms.
- Penetration test.
- Monitoring and alerts.
- The assistant evaluation with a real key (Phase 6); manual Excel checks (Phase 9).
- Decisions:
  - should a deleted user's name in trip records stay or be anonymised?
  - Phase 8b.

**Engineering follow-ups**, recommended before trips larger than about 30 people:

1. Cursor-paginate the expense register (today up to 500 expenses with all shares, about 4 MB for 100 members).
2. Cache the admin reconciliation by ledger sequence, and keep a spending projection for the group dashboard.
3. Offline chat cache (the last 200 messages per group).
4. Optional ledger hash chain.
