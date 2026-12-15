import * as Crypto from 'expo-crypto';

/** A random key for Idempotency-Key headers: create once per user action and reuse it on retry. */
export function newIdempotencyKey(): string {
  return Crypto.randomUUID();
}
