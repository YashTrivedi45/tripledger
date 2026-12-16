import { createStore } from 'zustand/vanilla';

import type { ContributionInput, ExpenseInput } from '@/api/finance';
import { ApiError } from '@/api/errors';

/**
 * Financial outbox: expenses and fund contributions recorded while offline wait here and are sent when the phone
 * is back online. Every item keeps the idempotency key and clientRef it was created with, so a retry after a lost
 * response can never record the same money twice: the server answers a repeat with the original record.
 *
 * Only *proposals* are queued. Nothing here touches balances locally; the ledger changes only when the server
 * accepts the request (and, for proposals, when a member confirms it). Confirmations need a connection.
 */
export type OutboxItem =
  | (OutboxBase & { kind: 'expense'; input: ExpenseInput })
  | (OutboxBase & { kind: 'contribution'; input: ContributionInput });

interface OutboxBase {
  id: string;
  groupId: string;
  idempotencyKey: string;
  /** What the user sees in "Waiting to sync", e.g. "Dinner · ₹1,200.00". */
  summary: string;
  createdAt: string;
  attempts: number;
  /** pending: will be sent; failed: the server refused it and the user decides (retry or discard). */
  status: 'pending' | 'failed';
  error?: string;
  /** Epoch ms before which a pending item is not retried (server errors back off). */
  notBefore?: number;
}

export type NewOutboxItem =
  | Omit<Extract<OutboxItem, { kind: 'expense' }>, 'attempts' | 'status' | 'createdAt'>
  | Omit<Extract<OutboxItem, { kind: 'contribution' }>, 'attempts' | 'status' | 'createdAt'>;

export interface OutboxStorage {
  load(userId: string): Promise<OutboxItem[]>;
  save(userId: string, items: OutboxItem[]): Promise<void>;
  clear(userId: string): Promise<void>;
}

export interface OutboxDeps {
  send(item: OutboxItem): Promise<void>;
  storage: OutboxStorage;
  /** Called after an item reached the server, so screens can refetch. */
  onSynced(groupId: string): void;
  now?: () => number;
}

export interface OutboxState {
  items: OutboxItem[];
  flushing: boolean;
}

const BASE_BACKOFF_MS = 5_000;
const MAX_BACKOFF_MS = 5 * 60_000;

export function backoffMs(attempts: number): number {
  return Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS * 2 ** Math.max(0, attempts - 1));
}

/** What to do after a send failed. */
export function classify(e: unknown): 'offline' | 'retry-later' | 'refused' {
  if (!(e instanceof ApiError)) return 'refused';
  if (e.kind === 'network' || e.kind === 'timeout') return 'offline';
  // The request may have been applied before the response got lost: resend with the same key.
  if (e.kind === 'invalid-response') return 'retry-later';
  if (e.status !== undefined && (e.status >= 500 || e.status === 429 || e.status === 408))
    return 'retry-later';
  return 'refused';
}

/** Network errors and timeouts: the request should go to the outbox rather than fail. */
export const isOfflineError = (e: unknown) => classify(e) === 'offline';

export function createOutbox(deps: OutboxDeps) {
  const now = deps.now ?? Date.now;
  const store = createStore<OutboxState>(() => ({ items: [], flushing: false }));
  let userId: string | null = null;
  let flushing: Promise<void> | null = null;

  const items = () => store.getState().items;

  async function setItems(next: OutboxItem[]) {
    store.setState({ items: next });
    if (userId) await deps.storage.save(userId, next);
  }

  function update(id: string, patch: Partial<OutboxBase>) {
    return setItems(items().map((i) => (i.id === id ? ({ ...i, ...patch } as OutboxItem) : i)));
  }

  async function runFlush() {
    store.setState({ flushing: true });
    try {
      // Oldest first, one at a time: the order the user recorded things in is the order the group sees them.
      for (const snapshot of [...items()]) {
        const item = items().find((i) => i.id === snapshot.id);
        if (!item || item.status !== 'pending') continue;
        if (item.notBefore !== undefined && item.notBefore > now()) continue;
        const attempts = item.attempts + 1;
        try {
          await deps.send(item);
          await setItems(items().filter((i) => i.id !== item.id));
          deps.onSynced(item.groupId);
        } catch (e) {
          const outcome = classify(e);
          if (outcome === 'offline') {
            await update(item.id, { attempts });
            return; // still offline: the rest would fail the same way
          }
          if (outcome === 'retry-later') {
            await update(item.id, { attempts, notBefore: now() + backoffMs(attempts) });
          } else {
            const error = e instanceof ApiError ? e.userMessage : 'This could not be recorded.';
            await update(item.id, { attempts, status: 'failed', error, notBefore: undefined });
          }
        }
      }
    } finally {
      store.setState({ flushing: false });
    }
  }

  return {
    store,

    /** Signed in: load this user's queue. */
    async start(forUserId: string) {
      userId = forUserId;
      store.setState({ items: await deps.storage.load(forUserId) });
    },

    /** Leaving the signed-in app: forget the queue in memory. It stays stored for this user. */
    stop() {
      userId = null;
      store.setState({ items: [], flushing: false });
    },

    /** Deliberate sign-out or account deletion: the queue is discarded on this phone. */
    async discardAll(forUserId: string) {
      if (userId === forUserId) store.setState({ items: [] });
      await deps.storage.clear(forUserId);
    },

    async enqueue(item: NewOutboxItem) {
      const full = {
        ...item,
        attempts: 0,
        status: 'pending',
        createdAt: new Date(now()).toISOString(),
      } as OutboxItem;
      await setItems([...items().filter((i) => i.id !== item.id), full]);
    },

    /** Sends whatever is due. Concurrent calls share one run. */
    flush(): Promise<void> {
      if (!userId) return Promise.resolve();
      flushing ??= runFlush().finally(() => {
        flushing = null;
      });
      return flushing;
    },

    /** User asked to try a refused or waiting item again now. */
    async retry(id: string) {
      await update(id, { status: 'pending', error: undefined, notBefore: undefined });
      return this.flush();
    },

    async discard(id: string) {
      await setItems(items().filter((i) => i.id !== id));
    },

    pendingFor: (groupId: string) => items().filter((i) => i.groupId === groupId),
  };
}

export type Outbox = ReturnType<typeof createOutbox>;
