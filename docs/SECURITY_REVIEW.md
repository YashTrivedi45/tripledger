# TripLedger — Security review (Phase 10)

Reviewed 2026-12-16 against ARCHITECTURE §11 and the project rules. Scope: the backend API (all modules), the mobile
app, the container image, the deployment configuration and the CI pipeline. This is an internal review by the team
building the app. **It does not replace an independent penetration test**, which is recommended before a public launch
(see "Open items").

## 1. Summary

| | |
|---|---|
| Findings fixed in Phase 10 | 11 (§3) |
| Accepted risks | 7 (§4) |
| Open items before public launch | 4 (§5) |
| High/critical dependency advisories | none (npm); Maven via Dependabot (§4.3) |

The rules that matter most for money hold, and are tested: an LLM never writes the ledger (Phase 6); payments are
never auto-verified (Phase 8); every confirmed transaction is audited (Phases 5–9, with request ids since Phase 10);
financial records are append-only, and since Phase 10 the database itself refuses deletes on them (§3, F7).

## 2. ARCHITECTURE §11, measure by measure

| Area | Planned | Status | Evidence |
|---|---|---|---|
| Auth | Argon2id; 15-min RS256 access JWT with `kid` rotation; rotating hashed refresh tokens with reuse detection; rate limits; SecureStore | **Done** (`kid` added in Phase 10) | `AuthFlowTest` (12), `JwtAccessTokenIssuer`, `docs/runbooks/key-rotation.md` |
| Authorization | Membership check on every group resource; role/confirmer checks in use cases | **Done** | `GroupAccessService`, `FinancePolicy`, role-matrix API tests in each phase |
| Isolation | `groupId` in every query; cross-group tests | **Done** | Scenario G tests (Phases 3, 5, 7, 8, 9) |
| Input | Bean Validation, max lengths, amount bounds, strict JSON | **Done** | `FinanceRequests`, `FINANCE_MAX_AMOUNT`, validation tests |
| AI | Rate limits, token budget, untrusted input handling, minimal PII to the LLM | **Done** | Phase 6; `ExtractionEngine` limits; token counters (Phase 10 metrics) |
| Files | Presigned URLs, size/MIME limits, EXIF stripping, private bucket, per-group prefix | **Done** | Phase 7 `ReceiptService`, `ReceiptsApiTest` |
| Payments | Webhook HMAC, replay protection, no PIN/OTP/credentials | **Partly N/A**: no PSP integration exists (8b not built), so no webhooks. Payments are confirmed by the receiver only. No PIN/OTP/bank credential field exists anywhere | Phase 8 |
| Data protection | TLS everywhere, encryption at rest, secrets in a secret manager, PII-minimized logs | **Done**: TLS at the proxy + HSTS; release app builds refuse `http://` (F10); Atlas encrypts at rest; secrets only from env/mounted files; a log review found ids only, no message text or contact details | `docs/deploy/DEPLOYMENT.md`, `src/config/env.ts` |
| Financial integrity | Append-only ledger, reversal-only corrections, per-posting + nightly invariant check, optional hash chain, DB user without delete on ledger/audit | **Done** except the optional hash chain (§4.6). Nightly check added in Phase 10; DB role in Phase 10 (F7) | `LedgerPoster`, `LedgerIntegrityCheck`, `infra/ops/mongo-roles.js`, `infra/ops/verify-ledger.js` |
| Offline | Client outbox with clientRef + Idempotency-Key; "Pending sync"; confirmations online only; cached queries; last 200 chat messages cached | **Done** except the chat message cache (§4.5) | `src/features/offline/*`, `__tests__/outbox.test.ts` |

## 3. Findings fixed in Phase 10

| # | Finding | Severity | Fix | Verified by |
|---|---|---|---|---|
| F1 | Behind a load balancer every client has the balancer's IP, so the per-IP login/sign-up limits would throttle all users together. Trusting `X-Forwarded-For` naively would instead let attackers bypass them | High | Prod: forwarded headers honoured **only** from `TRUSTED_PROXIES`; the bundled Caddy proxy *replaces* the client's `X-Forwarded-For` | Deployed stack: 55 failed logins with 55 forged `X-Forwarded-For` values → 50×401 then 429 |
| F2 | No browser security headers | Low (API-only, but responses can be opened in a browser) | `nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `CSP: default-src 'none'`, `Cache-Control: no-store` on `/api/*`, HSTS in prod | `SecurityHeadersTest`, prod container |
| F3 | Health, metrics and OpenAPI shared the public port | Medium (information exposure) | Prod management interface on port 9000 (not published); proxy also answers 404 for `/q/*` | Prod container: `/q/health` on 8080 → 404, on 9000 → 200 |
| F4 | No way to delete an account (DPDP Act 2023 right to erasure) | Medium (compliance) | `GET /me/deletion-check`, `POST /me/delete` (password, rate-limited): erases name, email, phone, UPI ID, devices, notifications; revokes all sessions; keeps trip records under a placeholder; blocked while the user is a group's only admin or holds a live fund | `AccountDeletionApiTest`; mobile Profile → Delete account |
| F5 | Access tokens carried no key id, so keys could not be rotated without logging everyone out | Low | Optional `JWT_KEY_ID` adds `kid`; rotation procedure written | Prod container token header shows `kid` |
| F6 | No dependency monitoring | Medium | Dependabot (Maven, npm, Docker, Actions); CI fails on high/critical npm advisories in runtime dependencies | `.github/dependabot.yml`, `mobile.yml` |
| F7 | The API's DB user could delete or drop anything, so a compromised API could erase the ledger | High | `tripledgerApi` role: read/insert/update everywhere, **remove only on 4 personal/throwaway collections, no drop** | Auth-enabled replica set: API ran the load test and an account deletion under the role with 0 errors; `deleteOne` on `financial_ledger` and `drop` on `audit_logs` → Unauthorized |
| F8 | Same-group writes retried immediately on conflict, so a burst of postings to one trip became a retry storm (p95 8.6 s, ~4 postings/s); an availability risk | Medium | Jittered exponential backoff on transient transaction errors; per-group write queue on each instance | Load test: 9.4–11.8 postings/s in one 100-member trip, p95 0.6 s at 4 writers; ledger reconciles (§ PHASE-10) |
| F9 | Offline, the app showed the sign-in screen, and anything entered was lost | Medium (data loss for the user) | Opens offline from the cached profile; persisted query cache; financial outbox with original idempotency keys | `session.test.ts`, `outbox.test.ts` |
| F10 | A release build could be configured with an `http://` API URL | Medium | Release builds refuse non-HTTPS API URLs at start | `env.test.ts` |
| F11 | Container ran from a general-purpose base | Low | Distroless OpenJDK 21 base, uid 65532, read-only root filesystem, all capabilities dropped, no-new-privileges | Prod image run with `--read-only`; compose file |

## 4. Accepted risks (decisions the owner can revisit)

1. **Access token after account deletion.** An access token stays cryptographically valid for up to 15 minutes
   after deletion. Mitigated: `/me` answers 401 for a deleted user, every group membership is detached (group
   endpoints answer 404), refresh tokens are revoked. Removing the window would need a token deny-list.
2. **Trip records survive account deletion.** The deleted person's expenses, contributions and payments stay in their
   groups under the name they had, because other members' balances depend on them and financial records must never
   be silently deleted. Their contact details are erased. This is stated in the privacy policy and in the app before
   deletion. *Owner decision:* keep, or replace the name with "Former member" too.
3. **npm advisories: 20 moderate (0 high/critical)** in runtime dependencies, all in Expo/React Native build tooling
   (`glob`, `minimatch` chains); no fix without a breaking Expo downgrade. CI blocks any new high/critical advisory;
   Dependabot proposes upgrades.
4. **Maven CVE scan not run in this environment** (the NVD feed is not reachable from the build sandbox). Covered by
   GitHub Dependabot alerts on `backend/pom.xml`; enable "Dependabot alerts" in the repository settings.
5. **Chat history is not cached for offline reading** (planned: last 200 messages per group). Expenses, balances,
   fund, settlement and dashboards are cached; unsent chat messages were already kept since Phase 4.
6. **No ledger hash chain** (marked optional in §11). Tampering is prevented by the DB role (F7) and detected by the
   nightly reconciliation and `verify-ledger.js`; a hash chain would additionally prove history was not rewritten by
   a database administrator.
7. **The offline cache on the phone is not encrypted by the app.** It holds the user's groups, balances and expenses
   (no tokens: those are in the Keychain/Keystore). It relies on device encryption, which is on by default on
   current iOS and Android, and is wiped on sign-out and account deletion.

## 5. Open items before a public launch

1. Independent penetration test of the API and the app (OWASP ASVS L2 / MASVS-L1 scope).
2. Store listing privacy disclosures (Play Data safety, App Store privacy labels) from `docs/PRIVACY_POLICY.md`.
3. Turn on Atlas audit logging and database access alerts (`docs/deploy/ATLAS.md`).
4. Set the alert rules in `docs/deploy/DEPLOYMENT.md` §6 in the chosen monitoring system.

## 6. Things checked and found fine

- No secrets, URLs or credentials in the repository (grep for keys/tokens/`mongodb://` outside examples and tests).
- No UPI PIN, OTP, card or bank credential field in any API, document or screen.
- No Google Pay or bank history access; UPI deep links only open the user's own app.
- Logs: identifiers only; no message text, phone, email or UPI ID in log statements.
- CORS: not enabled (the only client is the native app).
- Object storage: private bucket; links expire in minutes; exports expire after 7 days.
- Account enumeration: login answers the same for wrong email and wrong password; sign-up of an existing email gives
  a conflict but is rate-limited per IP (10/hour).
