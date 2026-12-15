import AsyncStorage from '@react-native-async-storage/async-storage';
import { z } from 'zod';

import type { PendingStorage } from './controller';
import type { PendingMessage } from './model';

const PendingSchema = z.array(
  z.object({
    clientMessageId: z.string(),
    groupId: z.string(),
    text: z.string(),
    createdAt: z.string(),
    status: z.enum(['sending', 'failed', 'rejected']),
    error: z.string().optional(),
  }),
);

const key = (userId: string) => `tripledger.chat.pending.${userId}`;

/** Unsent messages, per user. Only message text the user typed is stored: no tokens or credentials. */
export const pendingStorage: PendingStorage = {
  async load(userId) {
    try {
      const raw = await AsyncStorage.getItem(key(userId));
      const parsed = PendingSchema.safeParse(raw ? JSON.parse(raw) : []);
      // After a restart nothing is in flight: everything not refused is waiting to be retried.
      return parsed.success
        ? parsed.data.map((p): PendingMessage => (p.status === 'sending' ? { ...p, status: 'failed' } : p))
        : [];
    } catch {
      return [];
    }
  },
  async save(userId, pending) {
    await AsyncStorage.setItem(key(userId), JSON.stringify(pending));
  },
  async clear(userId) {
    await AsyncStorage.removeItem(key(userId));
  },
};
