import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { notificationsApi } from '@/api/notifications';

export const notifications = notificationsApi(api);

export const notificationKeys = {
  feed: ['notifications', 'feed'] as const,
  unread: ['notifications', 'unread'] as const,
};

export const useNotificationFeed = () =>
  useInfiniteQuery({
    queryKey: notificationKeys.feed,
    queryFn: ({ pageParam }) => notifications.feed(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextBefore ?? undefined,
  });

/** The badge count; cheap (first page of one). Refreshed when the app comes back or a push arrives. */
export const useUnreadCount = () =>
  useQuery({
    queryKey: notificationKeys.unread,
    queryFn: async () => (await notifications.feed(undefined, 1)).unread,
    refetchInterval: 60_000,
  });

export function useMarkRead() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (ids?: string[]) => notifications.markRead(ids),
    onSettled: async () => {
      await qc.invalidateQueries({ queryKey: ['notifications'] });
    },
  });
}

export function useSendReminders(groupId: string) {
  return useMutation({ mutationFn: () => notifications.remind(groupId) });
}
