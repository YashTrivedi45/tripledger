import { z } from 'zod';

import type { ApiClient } from './client';
import { NoContent } from './schemas';

export const NotificationSchema = z.object({
  id: z.string(),
  groupId: z.string().nullable(),
  type: z.string(),
  title: z.string(),
  body: z.string(),
  /** Where tapping it leads: groupId, screen (expense, fund, settle, chat, export, dashboard) and an id. */
  data: z.record(z.string(), z.string()),
  read: z.boolean(),
  createdAt: z.string(),
});
export type AppNotification = z.infer<typeof NotificationSchema>;

export const FeedSchema = z.object({
  items: z.array(NotificationSchema),
  unread: z.number(),
  /** Pass as `before` for the next page; null at the end. */
  nextBefore: z.string().nullable(),
});
export type Feed = z.infer<typeof FeedSchema>;

export function notificationsApi(client: ApiClient) {
  return {
    feed: (before?: string, limit = 30) => {
      const q = new URLSearchParams({ limit: String(limit) });
      if (before) q.set('before', before);
      return client.request(`/notifications?${q.toString()}`, { schema: FeedSchema });
    },
    /** No ids: mark everything read. */
    markRead: (ids?: string[]) =>
      client.request('/notifications/read', {
        method: 'POST',
        body: ids ? { ids } : {},
        schema: z.object({ marked: z.number(), unread: z.number() }),
      }),
    registerDevice: (deviceId: string, expoPushToken: string, platform: string) =>
      client.request(`/me/devices/${encodeURIComponent(deviceId)}`, {
        method: 'PUT',
        body: { expoPushToken, platform },
        schema: NoContent,
      }),
    unregisterDevice: (deviceId: string) =>
      client.request(`/me/devices/${encodeURIComponent(deviceId)}`, { method: 'DELETE', schema: NoContent }),
    /** Admin: nudge everyone with a payment to make or confirm. */
    remind: (groupId: string) =>
      client.request(`/groups/${encodeURIComponent(groupId)}/reminders`, {
        method: 'POST',
        body: {},
        schema: z.object({ notified: z.number() }),
      }),
  };
}
