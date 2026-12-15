# Phase 3 — Authentication & group management: report

Date: 2026-12-15 · Status: complete, awaiting approval for Phase 4

## What was built

### Backend

**Platform (shared kernel)**
- `CurrentUser`: the caller's user id and session id, taken from the verified JWT.
- `AuditWriter`: an append-only `audit_logs` collection, written inside the same transaction as the change it records.
- `IdempotencyService`: `Idempotency-Key` handling.
  - Stores the response, replays it for the same request, and rejects reuse of the key with a different body.
  - Keys expire after 48 h (TTL index).
- `RateLimiter`: a fixed-window, in-memory limiter. A 429 response carries `Retry-After`.
- `MongoTx`: runs raw driver operations (`findOneAndUpdate`, conditional updates, counts) inside the current `@Transactional` session.
  - Panache's own methods join the transaction automatically; raw `mongoCollection()` calls do not.
  - Without this, counters and version checks would escape a rollback.
- `MongoIndexes`, `MongoErrors`, `Ids`: index creation at startup, duplicate-key detection, and safe id parsing (a malformed id returns 404).
- Problem mapping now covers 401 (with `WWW-Authenticate: Bearer`), 403 and 429.

**Identity module** (`/api/v1/auth`, `/api/v1/me`)
- Register, login, refresh, logout, logout on all devices; profile read and update; password change.
- Passwords:
  - Hashed with **Argon2id** (BouncyCastle, PHC string, m=19 MiB, t=2, p=1), with transparent rehash on login.
  - Policy: 10–128 characters, and must not equal the email.
- **Access tokens**: RS256 JWT, 15 minutes. They carry `sub` and `sid` only; group roles are resolved per request.
- **Refresh tokens**:
  - Opaque `rt_…` tokens, stored only as SHA-256, valid for 30 days.
  - Rotated on every use. Reusing an old token revokes the whole session family (theft detection).
- Login is safe against enumeration: the same message for an unknown email or a wrong password, and a dummy hash keeps the timing equal.
- Login is throttled per email and per IP; registration is throttled per IP. Limits are configurable.
- Profile fields: phone (E.164, unique) and UPI ID (format-checked). No UPI PIN, OTP or bank credential is ever accepted or stored.

**Group module**

| Endpoint | Who |
|---|---|
| `GET/POST /groups` | signed-in user |
| `GET /groups/{gid}` | member |
| `PATCH/DELETE /groups/{gid}`, `POST /groups/{gid}/status` | admin |
| `GET /groups/{gid}/members` | member |
| `POST /groups/{gid}/members` (placeholders) | admin |
| `PATCH /groups/{gid}/members/{mid}` | admin, or the member themself (name and aliases only) |
| `DELETE /groups/{gid}/members/{mid}` | admin (remove) or the member themself (leave) |
| `POST/GET /groups/{gid}/invitations`, `DELETE …/{iid}` | admin |
| `GET /invitations/{code}`, `POST /invitations/{code}/accept` | signed-in user |

- **Group creation and editing**
  - The creator becomes admin **and common-fund custodian**, as agreed: the admin holds the fund.
  - The currency is locked once money has been recorded.
  - Edits use optimistic versions: a stale `version` returns 412 rather than silently overwriting.
  - Delete is a soft delete; the records are kept.
- **Placeholder members**
  - Admins add people who haven't installed the app yet, so they can be part of expenses from day one.
  - When they join through an invite, they *claim* their placeholder and keep the same `memberId`, so their history stays theirs.
- **Names and aliases**
  - Unique within a group, ignoring case and accents. This lets the AI resolve "Ravi bhai paid…" to exactly one person later.
  - Enforced in the service and by a unique index.
- **Role rules**
  - A group always has at least one admin.
  - The custodian cannot be demoted, removed or leave until custody is handed over (a later phase).
  - A placeholder cannot be an admin.
- **Removing and rejoining**
  - Removing a member or leaving keeps the record (`REMOVED`) and frees the name.
  - Rejoining reuses the same `memberId`.
  - `MemberRemovalGuard` is the hook the finance module will use to block removal while a member's balance isn't zero.
- **Invites**
  - 10-character Crockford-base32 codes (`ABCDE-12345`, typed loosely, about 50 bits of entropy) and `tripledger://join/CODE` links.
  - Defaults are 50 uses and 14 days. A personal invite for a placeholder is single-use.
  - Uses are counted atomically. Preview is rate-limited per user.
- **Isolation**: a non-member gets **404 on every group endpoint**, the same answer as for a group that doesn't exist (Scenario G).
- **Audit**: group created, updated, status changed and deleted; members added, updated, role changed, removed, left, joined, claimed and rejoined; invitations created and revoked.

### Mobile
- **Auth**
  - Sign-in and registration screens.
  - The refresh token is stored in **SecureStore** (Keychain / Keystore). The access token is kept in memory only.
  - The session is restored on launch.
  - The API client refreshes once on 401 and retries. Refresh is **single-flight**, so parallel 401s never reuse a rotated token and trip theft detection.
  - Route guards use Expo Router `Stack.Protected`.
- **Groups**
  - Groups tab: list, pull to refresh, "New group", "Join with a code".
  - Create group: dates, common fund toggle, suggested contribution. Amounts are decimal strings, and an idempotency key prevents duplicates on retry.
  - Group screen: members with admin, fund-holder, "not joined yet" and "you" tags, plus member actions (make or remove admin, personal invite, remove, leave).
  - Add names: paste one per line.
- **Invites**
  - Invite screen: code, share sheet and copy.
  - Join flow: enter a code or link, or open `tripledger://join/CODE`. A signed-out user is sent to sign in and then returned to the invite.
  - The join screen previews the group, lets you claim a placeholder ("Are you one of these people?") and handles name clashes.
- **Profile**: edit name, phone and UPI ID; sign out; sign out on all devices.

## Tests executed

| Suite | Result |
|---|---|
| Backend `./mvnw spotless:check verify` (real MongoDB replica set via Dev Services) | ✅ 69/69 — BUILD SUCCESS |
| — `MoneyTest` (platform) | 10/10 |
| — `Argon2PasswordHasherTest`, `IdentityRulesTest` | 9/9 |
| — `GroupDomainTest` (invite codes, names, membership rules) | 5/5 |
| — `PlatformSmokeTest` | 8/8 |
| — `AuthFlowTest`: register, duplicate, validation, login, enumeration-safe errors, throttling with Retry-After, 401 problem, refresh rotation **and reuse detection**, logout, logout on all devices, profile, phone uniqueness, password change | 12/12 |
| — `GroupApiTest`: creator is admin and custodian, validation, **idempotent create**, **412 on a stale edit**, admin-only actions, archive/soft delete | 7/7 |
| — `MemberApiTest`: case- and accent-insensitive name and alias uniqueness, **a failed batch rolls back completely** (proves the Mongo transactions work), role rules, self-edit only, leave/remove/rejoin keeps `memberId` | 5/5 |
| — `InvitationApiTest`: **Scenario A** (Yash plus 13 placeholders; Kedar claims his place; double-claim blocked; a new person joins), personal single-use invite, revoked and invalid codes, name clash then retry without using up the invite | 4/4 |
| — `GroupIsolationTest`: **Scenario G** (11 group endpoints → 404 for an outsider, nothing changed), unauthenticated → 401 | 2/2 |
| — `ArchitectureRulesTest` | 7/7 |
| Mobile `tsc` + ESLint + Prettier | ✅ clean |
| Mobile Jest: session restore, **single refresh for 3 concurrent 401s**, refresh rejected → signed out, offline → token kept, offline sign-out, client auth/refresh rules, invite-code normalization, dates, name parsing, sign-in screen (redirect to pending invite, error message), plus the Phase 2 suites | ✅ 50/50 |
| Mobile `expo export --platform android` | ✅ 1,530 modules bundled |

## Issues found and fixed during the phase
- **Phase 2 architecture rule was wrong.**
  - The "modules only use each other's application layer" rule treated `group.api` → `group.domain` as a violation. It only passed in Phase 2 because the modules were empty.
  - It is rewritten to check exactly what it claims: no module depends on another module's `domain`, `infrastructure` or `api`.
  - Verified by planting a `group → identity.domain` dependency: the rule flagged exactly that, and the plant was removed.
- **Raw Mongo driver calls ran outside the transaction.** Added `MongoTx`, so atomic counters and version checks roll back with everything else. Proven by the batch-rollback test.
- Panache `findById` clashed with the repository port signatures; the repositories now use composition.
- All test traffic comes from one IP, so the per-IP login limits caused 429s in tests. The limits are now configuration, raised only in the `%test` profile.
- JAX-RS root-resource matching: invitation routes were split into a group-scoped resource and a `/invitations/{code}` resource.
- React Native Testing Library v14 `fireEvent` is async; tests now await it.

## Deviations from the Phase 1 plan (recorded in ARCHITECTURE.md where relevant)
- **Group access check**:
  - It is an explicit `GroupAccessService.requireMember(...)` call at the top of each group-scoped endpoint, not a `@GroupScoped` interceptor. That is simpler to read and to test, and the isolation tests cover every endpoint.
  - The returned `MemberContext` is passed into services. Group-scoped repository methods take `groupId`.
- **Outbox**: deferred to Phase 4 (chat), its first consumer. Nothing in Phase 3 needs asynchronous side effects.
- **Device push tokens**: deferred to Phase 8 (notifications).
- **Indexes** are created idempotently at startup by each module, not by a migration tool. That is fine while every index is additive.
- **Custody handover** (`POST /groups/{gid}/fund/custodian`) moves to the fund phase; until then the custodian is the creator.

## Known limitations
- The rate limiter is in-memory, which is correct for one API instance. Running several instances needs a shared store such as Redis or Mongo; noted for the deployment phase.
- Two transactions racing on the same group document (for example two people joining at the same instant) can get a MongoDB write conflict. The loser currently sees a 500 and can retry. A transparent retry of `TransientTransactionError` belongs with the finance work in Phase 5, where it matters most.
- Group status transitions through `SETTLING`/`SETTLED` arrive with settlement (Phase 5). Only archive and unarchive exist now.
- Deleting a group is not yet blocked by open balances (no ledger yet; Phase 5).

## Not verified here
- Running the app on a device or simulator: login, share sheet, deep-link handling from another app and SecureStore on real hardware. The logic is unit-tested and the bundle builds.
- iOS bundle export (CI does it).
- Production key configuration (`JWT_PRIVATE_KEY_LOCATION`/`JWT_PUBLIC_KEY_LOCATION`). Dev and test generate keys automatically; production requires real PEM files, documented in `backend/.env.example`.

## Remaining / next (Phase 4 — chat), pending your approval
- Chat messages per group (REST send with idempotent `clientMessageId`, history pagination, edit history, tombstones).
- WebSocket delivery with resume-from-sequence, plus the transactional outbox that feeds it.
- Mobile chat screen with an offline send queue.
