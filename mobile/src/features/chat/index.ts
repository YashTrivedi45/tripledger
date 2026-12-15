import * as Crypto from 'expo-crypto';

import { api, sessionManager } from '@/api';
import { chatApi } from '@/api/chat';
import { env } from '@/config/env';
import { createRealtimeClient, realtimeUrl } from '@/realtime/socket';

import { createChatController } from './controller';
import { pendingStorage } from './pendingStorage';
import { chatStore } from './store';

export const chat = chatApi(api);

type Listener = {
  inbox: () => void;
  members: (groupId: string) => void;
  finance: (groupId: string) => void;
};
const listeners: Listener = { inbox: () => undefined, members: () => undefined, finance: () => undefined };

/** React Query hooks register here so pushed changes refresh cached screens. */
export function setChatListeners(l: Listener) {
  listeners.inbox = l.inbox;
  listeners.members = l.members;
  listeners.finance = l.finance;
}

export const realtime = createRealtimeClient({
  url: realtimeUrl(env.apiUrl),
  getAccessToken: () => sessionManager.getAccessToken(),
  refreshAccessToken: () => sessionManager.refreshAccessToken(),
  onEvent: (e) => chatController.handleEvent(e),
  onStatus: (s) => chatStore.setConnection(s),
});

export const chatController = createChatController({
  api: chat,
  realtime,
  store: chatStore,
  storage: pendingStorage,
  newClientMessageId: () => `m-${Crypto.randomUUID().replace(/-/g, '')}`,
  onInboxChanged: () => listeners.inbox(),
  onMembersChanged: (groupId) => listeners.members(groupId),
  onFinanceChanged: (groupId) => listeners.finance(groupId),
});

export { chatStore, useChatStore } from './store';
