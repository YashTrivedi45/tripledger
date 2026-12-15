# ADR 0003 — SeaweedFS for local S3-compatible storage

- Status: Accepted (2026-12-15)
- Context: The plan named MinIO for local object storage. MinIO no longer publishes `minio/minio` images on Docker Hub (pull access denied during Phase 2 setup).
- Decision: Use `chrislusf/seaweedfs` (Apache-2.0) with its S3 gateway on port 8333 in `infra/docker-compose.yml`. Production uses any S3-compatible service (AWS S3, Cloudflare R2, …). The backend only talks the S3 API, so the choice is a deployment detail.
- Consequences: Local credentials live in `infra/seaweedfs/s3.json` and are for development only. Buckets are created by the `s3-init` one-shot service.
