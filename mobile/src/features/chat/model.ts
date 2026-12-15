import type { Message, MessagePage } from '@/api/chat';

/**
 * What the app holds for one group's conversation. Messages are keyed by id; a message seen twice (REST and
 * WebSocket, or a replay after reconnect) is kept once, in its newest version (highest rev).
 *
 * `rev` is the resume point: every change up to it has been applied. It only moves forward one step at a time on
 * live events; a jump means something was missed and the caller asks the server to replay from `rev`.
 */
export interface GroupChat {
  loaded: boolean;
  messages: Record<string, Message>;
  rev: number;
  /** Lowest seq loaded; live events for older messages that are not loaded are ignored. */
  oldestSeq: number | null;
  hasMoreBefore: boolean;
  /** The user was removed from the group (or it was deleted) while connected. */
  removed: boolean;
}

export const emptyChat: GroupChat = {
  loaded: false,
  messages: {},
  rev: 0,
  oldestSeq: null,
  hasMoreBefore: false,
  removed: false,
};

function merge(messages: Record<string, Message>, incoming: Message[]): Record<string, Message> {
  let next = messages;
  for (const m of incoming) {
    const current = next[m.id];
    if (!current || m.rev > current.rev) {
      if (next === messages) next = { ...messages };
      next[m.id] = m;
    }
  }
  return next;
}

function lowestSeq(messages: Message[], current: number | null): number | null {
  return messages.reduce<number | null>((low, m) => (low === null || m.seq < low ? m.seq : low), current);
}

/** First load: the newest page. */
export function loadLatest(page: MessagePage): GroupChat {
  return {
    ...emptyChat,
    loaded: true,
    messages: merge({}, page.messages),
    rev: page.rev,
    oldestSeq: lowestSeq(page.messages, null),
    hasMoreBefore: page.hasMore,
  };
}

/** Scrolling back: an older page. Does not move the resume point. */
export function loadOlder(chat: GroupChat, page: MessagePage): GroupChat {
  return {
    ...chat,
    messages: merge(chat.messages, page.messages),
    oldestSeq: lowestSeq(page.messages, chat.oldestSeq),
    hasMoreBefore: page.hasMore,
  };
}

/** A replay from the server: every change after our rev up to `rev`. */
export function applySync(chat: GroupChat, messages: Message[], rev: number): GroupChat {
  if (!chat.loaded) return chat;
  return { ...chat, messages: merge(chat.messages, inWindow(chat, messages)), rev: Math.max(chat.rev, rev) };
}

/** One live change (pushed, or returned by our own REST call). `gap` means changes before it were missed. */
export function applyLive(chat: GroupChat, m: Message): { chat: GroupChat; gap: boolean } {
  if (!chat.loaded) return { chat, gap: false };
  const messages = merge(chat.messages, inWindow(chat, [m]));
  if (m.rev === chat.rev + 1) return { chat: { ...chat, messages, rev: m.rev }, gap: false };
  return { chat: messages === chat.messages ? chat : { ...chat, messages }, gap: m.rev > chat.rev + 1 };
}

function inWindow(chat: GroupChat, messages: Message[]): Message[] {
  // A change to an old message we never loaded must not appear on its own above a gap in the conversation.
  return messages.filter((m) => chat.oldestSeq === null || m.seq >= chat.oldestSeq || chat.messages[m.id]);
}

export function ordered(chat: GroupChat): Message[] {
  return Object.values(chat.messages).sort((a, b) => a.seq - b.seq);
}

export function newestSeq(chat: GroupChat): number {
  return Object.values(chat.messages).reduce((max, m) => Math.max(max, m.seq), 0);
}

/** A message written on this phone that the server has not confirmed yet. */
export interface PendingMessage {
  clientMessageId: string;
  groupId: string;
  text: string;
  createdAt: string;
  /** sending: in flight or waiting to retry; failed: will retry when back online; rejected: the server refused. */
  status: 'sending' | 'failed' | 'rejected';
  error?: string;
}
