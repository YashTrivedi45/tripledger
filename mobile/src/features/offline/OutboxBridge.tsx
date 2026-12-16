import { onlineManager } from '@tanstack/react-query';
import { useEffect } from 'react';
import { AppState } from 'react-native';

import { useInvalidateFinance } from '@/features/finance/queries';

import { onOutboxSynced, outbox } from './index';

const RETRY_INTERVAL_MS = 30_000;

/** While signed in: loads the user's queued expenses and contributions and sends them whenever possible. */
export function OutboxBridge({ userId }: { userId: string }) {
  const invalidate = useInvalidateFinance();

  useEffect(() => onOutboxSynced((groupId) => void invalidate(groupId)), [invalidate]);

  useEffect(() => {
    let active = true;
    const flush = () => {
      if (active && onlineManager.isOnline()) void outbox.flush();
    };
    void outbox.start(userId).then(flush);
    const unsubscribeOnline = onlineManager.subscribe((online) => online && flush());
    const appState = AppState.addEventListener('change', (s) => s === 'active' && flush());
    const timer = setInterval(flush, RETRY_INTERVAL_MS); // picks up items whose backoff has passed
    return () => {
      active = false;
      unsubscribeOnline();
      appState.remove();
      clearInterval(timer);
      outbox.stop();
    };
  }, [userId]);

  return null;
}
