import { create } from 'zustand';

import type { Message, MessagePage } from '@/api/chat';
import type { ConnectionStatus } from '@/realtime/socket';

import * as model from './model';
import type { GroupChat, PendingMessage } from './model';

interface ChatState {
  connection: ConnectionStatus;
  chats: Record<string, GroupChat>;
  pending: Record<string, PendingMessage[]>;
  /** groupId → memberId → time (ms) the typing indicator expires. */
  typing: Record<string, Record<string, number>>;
}

const initial: ChatState = { connection: 'idle', chats: {}, pending: {}, typing: {} };

export const useChatStore = create<ChatState>(() => initial);

export const TYPING_VISIBLE_MS = 4000;
const typingTimers = new Map<string, ReturnType<typeof setTimeout>>();

const chatOf = (groupId: string) => useChatStore.getState().chats[groupId] ?? model.emptyChat;

function setChat(groupId: string, chat: GroupChat) {
  useChatStore.setState((s) => (s.chats[groupId] === chat ? s : { chats: { ...s.chats, [groupId]: chat } }));
}

function setPending(groupId: string, update: (list: PendingMessage[]) => PendingMessage[]) {
  useChatStore.setState((s) => ({ pending: { ...s.pending, [groupId]: update(s.pending[groupId] ?? []) } }));
}

/** Actions on the chat state. Kept outside React so the real-time controller can use them. */
export const chatStore = {
  getChat: chatOf,
  isLoaded: (groupId: string) => chatOf(groupId).loaded,

  loadLatest(groupId: string, page: MessagePage) {
    setChat(groupId, model.loadLatest(page));
  },
  loadOlder(groupId: string, page: MessagePage) {
    setChat(groupId, model.loadOlder(chatOf(groupId), page));
  },
  applySync(groupId: string, messages: Message[], rev: number) {
    setChat(groupId, model.applySync(chatOf(groupId), messages, rev));
    for (const m of messages) this.confirm(m);
  },
  /** Returns true if changes were missed and the caller should ask for a replay. */
  applyLive(groupId: string, m: Message): boolean {
    const { chat, gap } = model.applyLive(chatOf(groupId), m);
    setChat(groupId, chat);
    this.confirm(m);
    this.stopTyping(groupId, m.senderMemberId);
    return gap;
  },
  reset(groupId: string) {
    setChat(groupId, model.emptyChat);
  },
  markRemoved(groupId: string) {
    setChat(groupId, { ...chatOf(groupId), removed: true });
  },

  addPending(p: PendingMessage) {
    setPending(p.groupId, (list) => [...list.filter((x) => x.clientMessageId !== p.clientMessageId), p]);
  },
  updatePending(groupId: string, clientMessageId: string, patch: Partial<PendingMessage>) {
    setPending(groupId, (list) =>
      list.map((p) => (p.clientMessageId === clientMessageId ? { ...p, ...patch } : p)),
    );
  },
  removePending(groupId: string, clientMessageId: string) {
    setPending(groupId, (list) => list.filter((p) => p.clientMessageId !== clientMessageId));
  },
  /** The server has the message: drop the local copy. */
  confirm(m: Message) {
    if (!m.clientMessageId) return;
    const list = useChatStore.getState().pending[m.groupId];
    if (list?.some((p) => p.clientMessageId === m.clientMessageId))
      this.removePending(m.groupId, m.clientMessageId);
  },
  allPending(): PendingMessage[] {
    return Object.values(useChatStore.getState().pending).flat();
  },
  replacePending(all: PendingMessage[]) {
    const pending: Record<string, PendingMessage[]> = {};
    for (const p of all) (pending[p.groupId] ??= []).push(p);
    useChatStore.setState({ pending });
  },

  setTyping(groupId: string, memberId: string, now = Date.now()) {
    const key = `${groupId}:${memberId}`;
    const existing = typingTimers.get(key);
    if (existing) clearTimeout(existing);
    typingTimers.set(
      key,
      setTimeout(() => this.stopTyping(groupId, memberId), TYPING_VISIBLE_MS),
    );
    useChatStore.setState((s) => ({
      typing: { ...s.typing, [groupId]: { ...s.typing[groupId], [memberId]: now + TYPING_VISIBLE_MS } },
    }));
  },
  stopTyping(groupId: string, memberId: string | null) {
    if (memberId) {
      const key = `${groupId}:${memberId}`;
      const timer = typingTimers.get(key);
      if (timer) clearTimeout(timer);
      typingTimers.delete(key);
    }
    if (!memberId || !useChatStore.getState().typing[groupId]?.[memberId]) return;
    useChatStore.setState((s) => {
      const { [memberId]: _, ...rest } = s.typing[groupId] ?? {};
      return { typing: { ...s.typing, [groupId]: rest } };
    });
  },

  setConnection(connection: ConnectionStatus) {
    useChatStore.setState({ connection });
  },
  clear() {
    typingTimers.forEach(clearTimeout);
    typingTimers.clear();
    useChatStore.setState(initial, true);
  },
};
