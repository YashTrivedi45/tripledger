import { z } from 'zod';

import type { chatApi } from '@/api/chat';
import { MessageSchema } from '@/api/chat';
import { ApiError } from '@/api/errors';
import type { RealtimeClient, ServerEvent } from '@/realtime/socket';

import type { PendingMessage } from './model';
import type { chatStore as ChatStoreType } from './store';

type ChatApi = ReturnType<typeof chatApi>;
type ChatStore = typeof ChatStoreType;

/** Where unsent messages survive an app restart. */
export interface PendingStorage {
  load(userId: string): Promise<PendingMessage[]>;
  save(userId: string, pending: PendingMessage[]): Promise<void>;
  clear(userId: string): Promise<void>;
}

export interface ControllerDeps {
  api: ChatApi;
  realtime: RealtimeClient;
  store: ChatStore;
  storage: PendingStorage;
  newClientMessageId: () => string;
  /** The inbox (last message, unread counts) may have changed. */
  onInboxChanged: () => void;
  /** Membership of a group changed: refresh member lists. */
  onMembersChanged: (groupId: string) => void;
  /** Expenses, contributions or balances changed in a group. */
  onFinanceChanged?: (groupId: string) => void;
  now?: () => Date;
}

const SyncSchema = z.object({ groupId: z.string(), messages: z.array(MessageSchema), rev: z.number() });
const MessageEventSchema = z.object({ groupId: z.string(), message: MessageSchema });
const TypingSchema = z.object({ groupId: z.string(), memberId: z.string() });

/** Errors worth retrying automatically: offline, timeouts, server trouble, rate limiting. */
export function isRetryable(e: unknown): boolean {
  if (!(e instanceof ApiError)) return false;
  if (e.kind === 'network' || e.kind === 'timeout') return true;
  return e.kind === 'http' && (e.status === undefined || e.status >= 500 || e.status === 429);
}

/**
 * Keeps the local chat state in step with the server: loads history, applies pushed changes, replays what was
 * missed, and delivers messages written offline. Every message is sent with a client-generated id, so a retry
 * after a lost response never creates a duplicate.
 */
export function createChatController(deps: ControllerDeps) {
  const { api, realtime, store } = deps;
  const now = deps.now ?? (() => new Date());
  let userId: string | null = null;
  const inFlight = new Set<string>();
  const loading = new Map<string, Promise<void>>();
  const lastMarkedRead = new Map<string, number>();

  const resumeFrom = (groupId: string) => () =>
    store.isLoaded(groupId) ? store.getChat(groupId).rev : undefined;

  function ensureSubscribed(groupId: string) {
    if (!realtime.isSubscribed(groupId)) realtime.subscribe(groupId, resumeFrom(groupId));
  }

  async function persist() {
    if (userId) await deps.storage.save(userId, store.allPending());
  }

  async function deliver(p: PendingMessage) {
    if (inFlight.has(p.clientMessageId)) return;
    inFlight.add(p.clientMessageId);
    store.updatePending(p.groupId, p.clientMessageId, { status: 'sending', error: undefined });
    try {
      const message = await api.send(p.groupId, { clientMessageId: p.clientMessageId, text: p.text });
      if (store.applyLive(p.groupId, message)) realtime.resync(p.groupId);
      store.removePending(p.groupId, p.clientMessageId);
      deps.onInboxChanged();
    } catch (e) {
      if (isRetryable(e)) {
        store.updatePending(p.groupId, p.clientMessageId, { status: 'failed' });
      } else {
        const error = e instanceof ApiError ? e.userMessage : 'Message could not be sent';
        store.updatePending(p.groupId, p.clientMessageId, { status: 'rejected', error });
      }
    } finally {
      inFlight.delete(p.clientMessageId);
      await persist();
    }
  }

  async function reload(groupId: string) {
    const page = await api.history(groupId);
    store.loadLatest(groupId, page);
    // Anything that changed between reading the page and now is replayed from the page's rev.
    realtime.resync(groupId);
  }

  return {
    /** Signed in: restore unsent messages and connect. */
    async start(forUserId: string) {
      userId = forUserId;
      store.replacePending(await deps.storage.load(forUserId));
      realtime.start();
    },

    /** Signed out: disconnect and forget everything, including unsent messages, on this device. */
    async stop() {
      realtime.stop();
      store.clear();
      lastMarkedRead.clear();
      if (userId) await deps.storage.clear(userId);
      userId = null;
    },

    handleEvent(e: ServerEvent) {
      switch (e.type) {
        case 'ready':
          // (Re)connected: anything that failed while offline goes now.
          for (const p of store.allPending()) if (p.status === 'failed') void deliver(p);
          return;
        case 'sync': {
          const s = SyncSchema.safeParse(e);
          if (s.success) store.applySync(s.data.groupId, s.data.messages, s.data.rev);
          if (s.success && s.data.messages.length) deps.onInboxChanged();
          return;
        }
        case 'message.created':
        case 'message.updated':
        case 'message.deleted': {
          const m = MessageEventSchema.safeParse(e);
          if (!m.success) return;
          if (store.applyLive(m.data.groupId, m.data.message)) realtime.resync(m.data.groupId);
          deps.onInboxChanged();
          return;
        }
        case 'resync.required': {
          // Too much was missed to replay: start the conversation over from the newest page.
          if (!e.groupId) return;
          const wasLoaded = store.isLoaded(e.groupId);
          store.reset(e.groupId);
          if (wasLoaded) void reload(e.groupId).catch(() => undefined);
          deps.onInboxChanged();
          return;
        }
        case 'typing': {
          const t = TypingSchema.safeParse(e);
          if (t.success) store.setTyping(t.data.groupId, t.data.memberId);
          return;
        }
        case 'finance.changed':
          if (e.groupId) deps.onFinanceChanged?.(e.groupId);
          return;
        case 'members.changed':
          if (e.groupId) deps.onMembersChanged(e.groupId);
          deps.onInboxChanged();
          return;
        case 'group.removed':
          if (!e.groupId) return;
          store.markRemoved(e.groupId);
          realtime.unsubscribe(e.groupId);
          deps.onMembersChanged(e.groupId);
          deps.onInboxChanged();
          return;
      }
    },

    /** Live updates for these groups (e.g. everything in the inbox). */
    watch(groupIds: string[]) {
      groupIds.forEach(ensureSubscribed);
    },

    /** Opening a conversation: load the newest page once, then stay current through the socket. */
    open(groupId: string): Promise<void> {
      ensureSubscribed(groupId);
      if (store.isLoaded(groupId)) {
        realtime.resync(groupId);
        return Promise.resolve();
      }
      let p = loading.get(groupId);
      if (!p) {
        p = reload(groupId).finally(() => loading.delete(groupId));
        loading.set(groupId, p);
      }
      return p;
    },

    async loadOlder(groupId: string) {
      const chat = store.getChat(groupId);
      if (!chat.loaded || !chat.hasMoreBefore || chat.oldestSeq === null) return;
      store.loadOlder(groupId, await api.history(groupId, { beforeSeq: chat.oldestSeq }));
    },

    async send(groupId: string, text: string) {
      const p: PendingMessage = {
        clientMessageId: deps.newClientMessageId(),
        groupId,
        text,
        createdAt: now().toISOString(),
        status: 'sending',
      };
      store.addPending(p);
      await persist();
      await deliver(p);
    },

    retry(groupId: string, clientMessageId: string) {
      const p = store.allPending().find((x) => x.clientMessageId === clientMessageId);
      if (p) void deliver(p);
    },

    async discard(groupId: string, clientMessageId: string) {
      store.removePending(groupId, clientMessageId);
      await persist();
    },

    async edit(groupId: string, messageId: string, text: string) {
      const m = await api.edit(groupId, messageId, text);
      if (store.applyLive(groupId, m)) realtime.resync(groupId);
    },

    async remove(groupId: string, messageId: string) {
      const m = await api.remove(groupId, messageId);
      if (store.applyLive(groupId, m)) realtime.resync(groupId);
      deps.onInboxChanged();
    },

    /** Marks the conversation read up to seq; only ever moves forward, and skips repeats. */
    async markRead(groupId: string, seq: number) {
      if (seq <= (lastMarkedRead.get(groupId) ?? 0)) return;
      lastMarkedRead.set(groupId, seq);
      try {
        await api.markRead(groupId, seq);
        deps.onInboxChanged();
      } catch {
        lastMarkedRead.delete(groupId);
      }
    },

    typing(groupId: string) {
      realtime.typing(groupId);
    },
  };
}

export type ChatController = ReturnType<typeof createChatController>;
