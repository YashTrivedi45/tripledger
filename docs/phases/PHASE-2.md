# Phase 2 — Project initialization: report

Date: 2026-12-15 · Status: complete, awaiting approval for Phase 3 (authentication & group management)

## What was built

### Backend (`backend/`) — Quarkus 3.33.5 (LTS line), Java 21, Maven multi-module
- **Parent POM** with the Quarkus BOM, Spotless (Palantir Java Format), Jandex indexing for library modules, managed test libraries (AssertJ, jqwik, ArchUnit). Maven wrapper (3.9.11).
- **`platform`** (shared kernel):
  - `Money`: immutable `BigDecimal` amount, fixed scale 2, refuses >2 decimals, refuses mixing currencies, normalizes `-0.00`, minor-unit (paise) conversion.
  - RFC 9457 errors: `ErrorCode` (stable slugs), `ApiException`, `Problem`, `ProblemExceptionMappers` (validation → field list, malformed JSON → 400, unknown route → 404, unexpected → 500 with `errorId`, internals never leaked).
  - `ReplicaSetGuard`: startup fails if MongoDB cannot do multi-document transactions.
  - `ClockProducer`: injectable UTC clock.
- **Nine bounded-context modules** (`identity`, `group`, `chat`, `ai`, `finance`, `payment`, `notification`, `export`, `file`), each with `api` / `application` / `domain` / `infrastructure` packages and documented responsibilities. Empty by design until their phase.
- **`app`** (deployable): `/api/v1` root path, `GET /api/v1/meta`, health (`/q/health`, includes MongoDB), OpenAPI (`/q/openapi`, Swagger UI in dev), Prometheus metrics, JSON logs in prod, majority write concern, CORS for Expo web in dev only, `Dockerfile.jvm`.
- **`architecture-tests`**: 7 ArchUnit rules — framework-free domain, layer direction, modules only use each other's application layer, AI cannot touch finance internals, **no `double`/`float` fields in finance/payment/money**, nothing depends on the app module.

### Mobile (`mobile/`) — Expo SDK 58, React Native 0.88, React 19.3, TypeScript 6 (strict + `noUncheckedIndexedAccess`)
- Expo Router with the 5 main tabs (Home, Groups, Chat, Expenses, Profile) and empty states.
- React Native Paper (Material 3) light/dark themes following the system setting.
- TanStack Query provider (no retry on 4xx), Zustand installed (used from Phase 3).
- Typed API client: `/api/v1` prefix, bearer token hook, `Idempotency-Key` support, timeout, zod-validated responses, `problem+json` → `ApiError` with user-safe messages.
- `formatMoney` (Indian digit grouping, decimal.js, never JS floats) and `parseAmountInput`.
- Env config validated with zod (`EXPO_PUBLIC_API_URL`); Home shows a live server/compatibility status card.
- ESLint (eslint-config-expo flat + Prettier, `parseFloat` banned), Prettier, Jest (jest-expo) + Testing Library.

### Infrastructure & tooling
- `infra/docker-compose.yml`: MongoDB 8.0 single-node **replica set** (auto-initiated by healthcheck) and **SeaweedFS** S3 gateway with private `tripledger-receipts` / `tripledger-exports` buckets.
- GitHub Actions: `backend.yml` (format check, `verify` with Dockerized MongoDB, OpenAPI artifact) and `mobile.yml` (`npm run check`, expo-doctor, Android + iOS bundle export).
- `README.md`, `.editorconfig`, `.gitignore`, `backend/.env.example`, `mobile/.env.example`, ADRs 0001–0003.

## Tests executed

| Suite | Result |
|---|---|
| Backend `./mvnw verify` — `MoneyTest` (8 example + 2 property tests, 1,000 tries each) | ✅ 10/10 |
| Backend `PlatformSmokeTest` (`@QuarkusTest` against a real MongoDB replica set container): readiness incl. Mongo, `/meta`, OpenAPI, 404/400/409/500 problem+json, validation field list, no internal leak | ✅ 8/8 |
| Backend `ArchitectureRulesTest` | ✅ 7/7 — also verified that a deliberately added `double` field in `finance.domain` makes the build fail |
| Spotless format check | ✅ |
| Packaged API (`quarkus-run.jar`, prod profile) against the compose replica set: health UP, `/meta`, 404 problem | ✅ manual run |
| Mobile `npm run check`: `tsc`, ESLint, Prettier, Jest (money, env, API client, component render) | ✅ 27/27 |
| Mobile `expo export --platform android` (Metro + Hermes bundle) | ✅ |

## Issues found and fixed during the phase
- Problem `instance` dropped the `/api/v1` prefix → now uses the full request path (caught by the smoke test).
- MinIO's Docker Hub images are no longer available → switched to SeaweedFS (ADR 0003).
- ESLint 10 breaks `eslint-config-expo`'s React rules → pinned to ESLint 9.
- npm nested `eslint-import-resolver-typescript`, so the import plugin loaded TypeScript as a resolver → installed the resolver at top level.
- TypeScript 6 no longer includes `@types/*` by default → `types: ["jest", "node"]` in `tsconfig.json`.
- `react-dom` 19.3.1 conflicted with Expo's React 19.3.0 → pinned `react-dom@19.3.0` (Expo's bundled version).

## Not verified here (needs network or devices this sandbox lacks)
- `expo-doctor`: 2 checks (config schema, React Native Directory) need Expo's servers, which this sandbox blocks; 18/20 passed. CI runs it.
- `npx expo install` online version checks; versions came from the SDK's own bundled table (`EXPO_OFFLINE=1`).
- iOS bundle export and running on a physical device / simulator.
- GitHub Actions workflows have not run yet (no remote repository).

## Remaining before / within Phase 3
- Push the repository to GitHub so CI runs.
- Phase 3: JWT keys & auth (register/login/refresh/logout, Argon2id, refresh rotation), users/profile, groups, members (placeholders + aliases), invitations & deep links, `@GroupScoped` isolation, idempotency store, outbox skeleton, mobile auth flow with SecureStore, Scenario A and G tests.
