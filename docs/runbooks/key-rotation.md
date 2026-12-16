# Rotating keys and secrets

Rotate on a schedule (JWT signing key yearly, other secrets per provider policy) and **immediately** on suspected
exposure.

## JWT signing key

The API signs access tokens (15 min) with one RS256 private key and verifies with the matching public key; tokens
carry the key id (`kid`, from `JWT_KEY_ID`). Refresh tokens are opaque database records and are not affected by a key
change.

**Scheduled rotation (users notice nothing):**

1. Generate the new pair and pick a new id, e.g. `k-2027-12`:
   `openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out jwt-private.pem && openssl pkey -in jwt-private.pem -pubout -out jwt-public.pem`
2. Deploy the API with the new private key, the new public key and `JWT_KEY_ID=k-2027-12`, one instance at a time.
   During the rollout (and for up to 15 minutes after), some access tokens are signed with the old key and are
   rejected by new instances: the app refreshes transparently on that 401 (one extra request), so users stay signed
   in.
3. Destroy the old private key in the secret manager after 1 hour.

(To avoid even the extra refresh, publish both public keys as a JWKS: set `mp.jwt.verify.publickey.location` to a
JWKS file holding the old and new keys with their `kid`s, deploy, then switch the signing key. Worth it with many
instances.)

**Emergency (key leaked):** do the same without waiting, and also revoke all refresh tokens so every session must
sign in again: `db.refresh_tokens.updateMany({ revokedAt: null }, { $set: { revokedAt: new Date() } })` (run by a
database administrator; record it in the incident). Anyone holding the leaked key could mint tokens until the new key
is live.

## Other secrets

| Secret | Rotate | Notes |
|---|---|---|
| Atlas `tripledger-api` password | Atlas → Database Access → Edit password; update `MONGODB_URI`; rolling restart | Or create a second user, switch, delete the first (no downtime) |
| S3 access key | Create a new key, update `S3_*`, rolling restart, delete the old key | Presigned URLs signed with the old key stop working: they live minutes |
| `ANTHROPIC_API_KEY` | Create a new key in the Claude Console, update, restart, revoke the old one | |
| `EXPO_ACCESS_TOKEN` | Expo dashboard → Access tokens | |
| Backup bucket credentials | Provider console | Keep backups readable after rotation |
