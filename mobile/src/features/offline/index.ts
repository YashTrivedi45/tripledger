import { useStore } from 'zustand';

import { finance } from '@/features/finance/queries';

import { createOutbox, type OutboxItem } from './outbox';
import { outboxStorage } from './storage';

type SyncListener = (groupId: string) => void;
const syncListeners = new Set<SyncListener>();

/** The app's one outbox. Started and flushed by OutboxBridge while signed in. */
export const outbox = createOutbox({
  storage: outboxStorage,
  async send(item) {
    if (item.kind === 'expense') await finance.createExpense(item.groupId, item.input, item.idempotencyKey);
    else await finance.createContribution(item.groupId, item.input, item.idempotencyKey);
  },
  onSynced: (groupId) => syncListeners.forEach((l) => l(groupId)),
});

export function onOutboxSynced(listener: SyncListener) {
  syncListeners.add(listener);
  return () => {
    syncListeners.delete(listener);
  };
}

const EMPTY: OutboxItem[] = [];

export function useOutboxItems(groupId?: string, kind?: OutboxItem['kind']): OutboxItem[] {
  const items = useStore(outbox.store, (s) => s.items);
  if (!groupId) return items.length ? items : EMPTY;
  return items.filter((i) => i.groupId === groupId && (!kind || i.kind === kind));
}

export { isOfflineError } from './outbox';
export type { OutboxItem } from './outbox';
