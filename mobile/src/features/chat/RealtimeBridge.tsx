import { useQueryClient } from '@tanstack/react-query';
import { useEffect } from 'react';
import { AppState } from 'react-native';

import { useSession } from '@/auth/session';
import { financeKeys } from '@/features/finance/queries';
import { groupKeys } from '@/features/groups/queries';

import { chatController, realtime, setChatListeners } from './index';
import { chatKeys } from './queries';

/**
 * Keeps the real-time connection open while signed in and the app is in the foreground. In the background the
 * socket is closed; coming back reconnects and replays whatever was missed.
 */
export function RealtimeBridge({ userId }: { userId: string }) {
  const qc = useQueryClient();

  useEffect(() => {
    let timer: ReturnType<typeof setTimeout> | null = null;
    setChatListeners({
      // Bursts of messages refresh the inbox once.
      inbox: () => {
        timer ??= setTimeout(() => {
          timer = null;
          void qc.invalidateQueries({ queryKey: chatKeys.inbox });
        }, 500);
      },
      members: (groupId) => void qc.invalidateQueries({ queryKey: groupKeys.detail(groupId) }),
      finance: (groupId) => {
        void qc.invalidateQueries({ queryKey: financeKeys.group(groupId) });
        void qc.invalidateQueries({ queryKey: financeKeys.summary });
      },
    });
    return () => {
      if (timer) clearTimeout(timer);
    };
  }, [qc]);

  useEffect(() => {
    void chatController.start(userId);
    const sub = AppState.addEventListener('change', (state) => {
      if (state === 'active') realtime.start();
      else if (state === 'background') realtime.stop();
    });
    const unsubToken = useSession.subscribe((s, prev) => {
      if (s.accessToken && s.accessToken !== prev.accessToken) realtime.reauthenticate(s.accessToken);
    });
    return () => {
      sub.remove();
      unsubToken();
      void chatController.stop();
    };
  }, [userId]);

  return null;
}
