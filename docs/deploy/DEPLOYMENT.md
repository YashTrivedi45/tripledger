# Deploying TripLedger

Production shape: a stateless **API container** (one or more hosts) behind a **TLS proxy**, **MongoDB Atlas** for all
data, a private **S3-compatible bucket** for receipts and exports, and the **mobile app built with EAS**. Nothing on
the API host needs backing up.

```
phone ──HTTPS──▶ proxy (TLS, :443) ──▶ API (:8080) ──▶ MongoDB Atlas (replica set, TLS)
                                         │  └──────────▶ S3 bucket (receipts, exports)
                     monitoring ◀── :9000 (health, metrics; never public)
```

## 1. One-time setup

1. **MongoDB Atlas**: follow [ATLAS.md](ATLAS.md) (cluster, network access, roles, users, backups).
2. **Object storage**: a private bucket (e.g. S3, Cloudflare R2, GCS in S3 mode). Block public access. CORS is not
   needed. Create an access key limited to that bucket (`GetObject`, `PutObject`, `DeleteObject`, `HeadBucket`,
   `ListBucket`). Add a lifecycle rule deleting `groups/*/exports/` objects after 8 days (the API also expires them
   after 7).
3. **JWT signing key** (keep the private key in your secret manager):
   ```bash
   openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private.pem
   openssl pkey -in jwt-private.pem -pubout -out jwt-public.pem
   ```
   Pick a key id, e.g. `k-2026-12`, for `JWT_KEY_ID`. Rotation: [key-rotation runbook](../runbooks/key-rotation.md).
4. **Expo**: `cd mobile && npx eas-cli init` (adds the EAS project id to the app config: required for push), then
   create an Expo access token for the API (`EXPO_ACCESS_TOKEN`) if "enhanced push security" is on.
5. **Anthropic API key** (optional: without it the chat assistant is off and everything else works).
6. **DNS**: an `A`/`AAAA` record for the API domain pointing at the API host (or the load balancer).

## 2. Configuration

Every setting is an environment variable; [`backend/.env.example`](../../backend/.env.example) documents each one
and [`infra/deploy/api.env.example`](../../infra/deploy/api.env.example) lists what production needs. The API refuses
to start without `MONGODB_URI` and the JWT key files. Never commit `api.env`, keys or backups (`.gitignore` covers
them).

| Variable | Production value |
|---|---|
| `MONGODB_URI` | Atlas SRV string for the `tripledger-api` user |
| `JWT_PRIVATE_KEY_LOCATION`, `JWT_PUBLIC_KEY_LOCATION` | mounted secret files |
| `JWT_ISSUER`, `JWT_KEY_ID` | `https://<api domain>`, current key id |
| `TRUSTED_PROXIES` | the proxy/load balancer addresses **only** (client IPs for rate limits come from them) |
| `S3_*` | bucket, region, endpoint, key; `S3_PATH_STYLE=false` for AWS |
| `ANTHROPIC_API_KEY`, `PUSH_ENABLED`, `EXPO_ACCESS_TOKEN` | optional features |
| `MANAGEMENT_PORT` | default 9000; keep it private |

## 3. Releasing the API

1. Merge to `main`; the Backend workflow must be green (tests, formatting, image build).
2. Tag a version: `git tag v1.0.0 && git push origin v1.0.0`. The **Release image** workflow runs the full test suite
   and publishes `ghcr.io/yashtrivedi45/tripledger/api:1.0.0` with an SBOM and a signed build-provenance attestation.
3. On the host (single-host layout, [`infra/deploy/docker-compose.prod.yml`](../../infra/deploy/docker-compose.prod.yml)):
   ```bash
   cd infra/deploy
   # api.env and secrets/jwt-*.pem in place (chmod 600)
   TRIPLEDGER_VERSION=1.0.0 API_DOMAIN=api.example.com docker compose -f docker-compose.prod.yml up -d
   curl -fsS http://127.0.0.1:9000/q/health/ready
   ```
   The proxy (Caddy) gets a Let's Encrypt certificate automatically, redirects HTTP to HTTPS and hides `/q/*`.
4. Smoke test: `curl -fsS https://api.example.com/api/v1/meta`, sign in on a phone, open a group.
5. **Rollback**: run step 3 with the previous version. Schema changes are additive (new fields and indexes only), so
   the previous version keeps working on the same database.

Kubernetes or a PaaS works the same way: run the image with the variables above, a read-only root filesystem and
`/tmp` writable; readiness probe `GET :9000/q/health/ready`, liveness `GET :9000/q/health/live`; several replicas
are fine: the API is stateless, and background jobs (outbox, push, exports, AI extraction, reminders) claim work
with leases or once-a-day keys in MongoDB. The nightly ledger check is read-only and runs on every instance, so a
failing group gets one audit entry per instance.

Resources: 1 GB memory per instance is enough for the load test in PHASE-10 (JVM heap is 75% of the container
limit). Start with 2 instances for availability.

## 4. Mobile releases (EAS)

Profiles are in [`mobile/eas.json`](../../mobile/eas.json); the API URL is **not** in the repository. Set it per EAS
environment once:

```bash
cd mobile
npx eas-cli env:create --environment production --name EXPO_PUBLIC_API_URL --value https://api.example.com --visibility plaintext
npx eas-cli env:create --environment preview --name EXPO_PUBLIC_API_URL --value https://staging-api.example.com --visibility plaintext
```

Then:

```bash
npx eas-cli build --profile preview --platform android      # installable APK for testers
npx eas-cli build --profile production --platform all       # store builds (version numbers auto-increment)
npx eas-cli submit --profile production --platform android  # needs the Play service account configured in EAS
```

Release builds refuse to start with a non-HTTPS API URL. Before the first store release, fill in the store privacy
forms from [PRIVACY_POLICY.md](../PRIVACY_POLICY.md) and host the policy at a public URL.

## 5. Health and metrics

On the management port (9000), never exposed publicly:

| Endpoint | Meaning |
|---|---|
| `/q/health/live` | process alive; includes the last nightly ledger check (never fails liveness) |
| `/q/health/ready` | MongoDB reachable: take the instance out of rotation if down |
| `/q/health/group/dependencies` | object storage reachable (receipts/exports degrade, the API stays up) |
| `/q/metrics` | Prometheus metrics |

Logs are JSON on stdout; every line of a request carries `requestId` (also in the `X-Request-Id` response header and
in audit entries), which ties a user's report to the logs and the audit trail.

## 6. Alerts to configure

| Alert | Condition | Runbook |
|---|---|---|
| **Ledger unreconciled** (page) | `tripledger_ledger_unreconciled_groups > 0` | [ledger-reconciliation](../runbooks/ledger-reconciliation.md) |
| Nightly check missing | no increase of `tripledger_ledger_integrity_runs_total` for 26 h | [ledger-reconciliation](../runbooks/ledger-reconciliation.md) |
| Outbox stuck | `tripledger_outbox_oldest_pending_seconds > 600` or `tripledger_outbox_failed > 0` | [outbox](../runbooks/outbox.md) |
| API errors | 5xx rate > 2% for 5 min (`http_server_requests_seconds_count{status=~"5.."}`) | [incident](../runbooks/incident.md) |
| API down | readiness failing on all instances for 2 min | [incident](../runbooks/incident.md) |
| Export failures | `increase(tripledger_exports_total{result="failed"}[1h]) > 3` | [export-failures](../runbooks/export-failures.md) |
| Push failing | `rate(tripledger_push_messages_total{result="unreachable"}[15m]) > 0` for 30 min | [incident](../runbooks/incident.md) |
| Backups | Atlas backup failure email / missing nightly archive | [restore](../runbooks/restore.md) |

## 7. Load testing

[`loadtest/trip-load.js`](../../loadtest/trip-load.js) (k6) simulates one 100-member trip under concurrent writes and
reads, settles it, and checks the ledger reconciles. Run it against staging only:
`k6 run -e BASE_URL=https://staging-api.example.com loadtest/trip-load.js` (staging must list the load generator in
`TRUSTED_PROXIES`, or run it from inside the network). Results from Phase 10 are in
[PHASE-10.md](../phases/PHASE-10.md).
