import AsyncStorage from '@react-native-async-storage/async-storage';
import { z } from 'zod';

import type { OutboxItem, OutboxStorage } from './outbox';

const ItemSchema = z
  .object({
    id: z.string(),
    kind: z.enum(['expense', 'contribution']),
    groupId: z.string(),
    idempotencyKey: z.string(),
    summary: z.string(),
    createdAt: z.string(),
    attempts: z.number(),
    status: z.enum(['pending', 'failed']),
    error: z.string().optional(),
    notBefore: z.number().optional(),
    input: z.record(z.string(), z.unknown()),
  })
  .passthrough();

const key = (userId: string) => `tripledger.outbox.${userId}`;

/**
 * Queued expenses and contributions, per user. Holds only what the user typed into the form (amounts, names of
 * things, member ids): never tokens, UPI PINs or bank details.
 */
export const outboxStorage: OutboxStorage = {
  async load(userId) {
    try {
      const raw = await AsyncStorage.getItem(key(userId));
      const parsed = z.array(ItemSchema).safeParse(raw ? JSON.parse(raw) : []);
      return parsed.success ? (parsed.data as unknown as OutboxItem[]) : [];
    } catch {
      return [];
    }
  },
  async save(userId, items) {
    await AsyncStorage.setItem(key(userId), JSON.stringify(items));
  },
  async clear(userId) {
    await AsyncStorage.removeItem(key(userId));
  },
};
