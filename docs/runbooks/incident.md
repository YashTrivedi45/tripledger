# Incident response

1. **Declare**: open an incident record (time, symptom, who is on it). One person coordinates.
2. **Assess** (5 min):
   - `curl -fsS http://127.0.0.1:9000/q/health/ready` on each API host (readiness = MongoDB reachable).
   - `curl -fsS http://127.0.0.1:9000/q/health/group/dependencies` (object storage).
   - Logs: `docker compose -f infra/deploy/docker-compose.prod.yml logs --since 15m api | grep '"level":"ERROR"'`.
     A user's report with an `X-Request-Id` (or the time) finds their exact request: `grep <requestId>`.
   - Atlas: cluster status, recent elections, connections.
   - Metrics: 5xx rate, `tripledger_outbox_*`, `tripledger_ledger_unreconciled_groups`.
3. **Mitigate** first, investigate later:
   - API unhealthy after a release → roll back to the previous image version (DEPLOYMENT.md §3, step 5).
   - MongoDB unreachable → check Atlas status and network access list; the API recovers on its own when it returns.
   - Object storage down → receipts and exports fail with 503; everything else works. Wait or fail over the bucket.
   - Abuse / traffic spike → block at the proxy or load balancer; rate limits already protect sign-in.
   - Claude API errors → the assistant degrades to "could not read that"; manual forms work. Turn it off with
     `AI_ENABLED=false` if needed.
   - Suspected compromise → rotate secrets ([key-rotation.md](key-rotation.md)); `POST /auth/logout-all` per
     affected user, or rotate the JWT key to sign everyone out.
4. **Money is involved?** Run the ledger check ([ledger-reconciliation.md](ledger-reconciliation.md)) before
   declaring the incident over.
5. **Communicate**: tell affected groups what happened and whether any money records changed (they cannot change
   silently: every change is a journal with an audit entry).
6. **Close**: root cause, timeline, follow-up actions. Personal-data breach? The Data Protection Board of India and
   affected users must be informed (DPDP Act 2023; see the privacy policy). Decide within 24 hours of discovery.
