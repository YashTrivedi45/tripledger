# TripLedger

AI-powered group trip expenses: chat-based expense capture, a custodian-held common fund, an auditable double-entry ledger and optimized settlements.

- Architecture and plan: [`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)
- Decisions: [`docs/adr/`](docs/adr)
- Phase reports: [`docs/phases/`](docs/phases)

## Repository layout

| Path | What |
|---|---|
| `backend/` | Quarkus 3.33 (LTS) / Java 21 modular monolith (Maven multi-module) |
| `mobile/` | Expo SDK 58 / React Native / TypeScript app (Expo Router, React Native Paper, TanStack Query, Zustand) |
| `infra/` | Local infrastructure: MongoDB replica set + SeaweedFS (S3-compatible) via Docker Compose |
| `docs/` | Architecture, ADRs, phase reports |
| `.github/workflows/` | CI for backend and mobile |

## Prerequisites

- Java 21, Docker (for MongoDB; tests start their own container automatically)
- Node.js 22 + npm
- For devices: Expo Go is not enough once native modules are added. Use a development build (`npx expo run:android|ios` or EAS).

## Run locally

Start the local infrastructure (MongoDB replica set and S3 store):

```bash
docker compose -f infra/docker-compose.yml up -d --wait
```

Start the API in dev mode against it (live reload, Swagger UI at http://localhost:8080/q/swagger-ui):

```bash
cd backend && QUARKUS_MONGODB_CONNECTION_STRING='mongodb://localhost:27017/?replicaSet=rs0&directConnection=true' ./mvnw quarkus:dev -pl app -am
```

Without the connection string, Quarkus Dev Services starts a throwaway MongoDB container itself.

Start the mobile app (copy `mobile/.env.example` to `mobile/.env` first; on a phone use your computer's LAN IP):

```bash
cd mobile && npm install && npx expo start
```

## Checks

```bash
cd backend && ./mvnw verify
```

```bash
cd mobile && npm run check
```

Formatting: `./mvnw spotless:apply` (backend), `npm run format` (mobile).

## Useful endpoints

| Endpoint | Purpose |
|---|---|
| `GET /api/v1/meta` | API name, version, API version, server time |
| `GET /q/health/ready` | Readiness (includes MongoDB) |
| `GET /q/openapi` | OpenAPI document |
| `GET /q/metrics` | Prometheus metrics |
| `/q/swagger-ui` | Swagger UI (dev only) |

## Configuration

All secrets come from environment variables; see `backend/.env.example` and `mobile/.env.example`. Nothing secret is committed. Values in `mobile/.env` are bundled into the app and are public by nature.
