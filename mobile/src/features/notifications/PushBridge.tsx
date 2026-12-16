import { useQueryClient } from '@tanstack/react-query';
import * as Notifications from 'expo-notifications';
import { useRouter } from 'expo-router';
import { useEffect } from 'react';

import { sessionManager } from '@/api';

import { registerForPush, unregisterPush } from './push';
import { notifications } from './queries';
import { notificationHref } from './routes';

Notifications.setNotificationHandler({
  handleNotification: async () => ({
    shouldShowBanner: true,
    shouldShowList: true,
    shouldPlaySound: false,
    shouldSetBadge: false,
  }),
});

/** While signed in: registers the phone for push, opens the right screen on tap, refreshes the feed on arrival. */
export function PushBridge() {
  const router = useRouter();
  const qc = useQueryClient();

  useEffect(() => {
    void registerForPush(notifications);
    const off = sessionManager.onBeforeSignOut(() => unregisterPush(notifications));
    const open = (r: Notifications.NotificationResponse | null) => {
      const href = notificationHref(r?.notification.request.content.data);
      if (href) router.push(href as never);
    };
    open(Notifications.getLastNotificationResponse());
    const tapped = Notifications.addNotificationResponseReceivedListener(open);
    const received = Notifications.addNotificationReceivedListener(() => {
      void qc.invalidateQueries({ queryKey: ['notifications'] });
      void qc.invalidateQueries({ queryKey: ['finance'] });
    });
    return () => {
      off();
      tapped.remove();
      received.remove();
    };
  }, [router, qc]);

  return null;
}
