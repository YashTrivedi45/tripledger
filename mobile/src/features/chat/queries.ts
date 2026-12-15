import { useQuery } from '@tanstack/react-query';
import { useEffect } from 'react';

import { chat, chatController } from './index';

export const chatKeys = { inbox: ['chats'] as const };

/** The inbox, kept live: every group in it is subscribed, so new messages update unread counts. */
export function useInbox() {
  const q = useQuery({ queryKey: chatKeys.inbox, queryFn: chat.inbox });
  const ids = q.data?.map((e) => e.groupId).join(',');
  useEffect(() => {
    if (ids) chatController.watch(ids.split(','));
  }, [ids]);
  return q;
}
