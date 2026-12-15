import { ApiError } from '@/api/errors';
import { createChatController, type PendingStorage } from '@/features/chat/controller';
import type { PendingMessage } from '@/features/chat/model';
import { chatStore, useChatStore } from '@/features/chat/store';
import type { RealtimeClient } from '@/realtime/socket';

import { msg } from '../test-utils/chatData';

function setup(initialPending: PendingMessage[] = []) {
  const saved: PendingMessage[][] = [];
  const storage: PendingStorage = {
    load: jest.fn(async () => initialPending),
    save: jest.fn(async (_u, p) => {
      saved.push(p);
    }),
    clear: jest.fn(async () => undefined),
  };
  const subscribed = new Set<string>();
  const realtime = {
    start: jest.fn(),
    stop: jest.fn(),
    subscribe: jest.fn((g: string) => subscribed.add(g)),
    unsubscribe: jest.fn((g: string) => subscribed.delete(g)),
    resync: jest.fn(),
    typing: jest.fn(),
    reauthenticate: jest.fn(),
    isSubscribed: (g: string) => subscribed.has(g),
    status: 'online',
  } as unknown as RealtimeClient;
  const api = {
    history: jest.fn(async () => ({ messages: [msg(1, 1)], hasMore: false, rev: 1 })),
    send: jest.fn(),
    edit: jest.fn(),
    remove: jest.fn(),
    markRead: jest.fn(async () => ({ lastReadSeq: 1 })),
  };
  let ids = 0;
  const onInboxChanged = jest.fn();
  const controller = createChatController({
    api: api as never,
    realtime,
    store: chatStore,
    storage,
    newClientMessageId: () => `m-client-${++ids}`,
    onInboxChanged,
    onMembersChanged: jest.fn(),
    now: () => new Date('2026-12-15T10:00:00Z'),
  });
  return { controller, api, realtime, storage, saved, onInboxChanged };
}

describe('chat controller', () => {
  beforeEach(() => chatStore.clear());

  it('opens a conversation once and stays subscribed', async () => {
    const t = setup();
    await Promise.all([t.controller.open('g1'), t.controller.open('g1')]);
    expect(t.api.history).toHaveBeenCalledTimes(1);
    expect(t.realtime.subscribe).toHaveBeenCalledTimes(1);
    expect(chatStore.getChat('g1').rev).toBe(1);
  });

  it('sends with a client id, shows it as pending, and confirms it', async () => {
    const t = setup();
    await t.controller.start('u1');
    await t.controller.open('g1');
    let resolve!: (m: unknown) => void;
    t.api.send.mockReturnValue(new Promise((r) => (resolve = r)));
    const sending = t.controller.send('g1', 'Dinner at 9');
    await new Promise((r) => setImmediate(r));
    expect(useChatStore.getState().pending.g1).toEqual([
      expect.objectContaining({ clientMessageId: 'm-client-1', status: 'sending', text: 'Dinner at 9' }),
    ]);
    expect(t.api.send).toHaveBeenCalledWith('g1', { clientMessageId: 'm-client-1', text: 'Dinner at 9' });
    resolve(msg(2, 2, { clientMessageId: 'm-client-1', text: 'Dinner at 9' }));
    await sending;
    expect(useChatStore.getState().pending.g1).toEqual([]);
    expect(chatStore.getChat('g1').messages.m2?.text).toBe('Dinner at 9');
    expect(t.saved.at(-1)).toEqual([]);
  });

  it('keeps an offline message and resends it with the same client id when back online', async () => {
    const t = setup();
    await t.controller.start('u1');
    await t.controller.open('g1');
    t.api.send.mockRejectedValueOnce(new ApiError('network', 'offline'));
    await t.controller.send('g1', 'hello');
    expect(useChatStore.getState().pending.g1?.[0]?.status).toBe('failed');
    expect(t.saved.at(-1)).toHaveLength(1); // survives an app restart

    t.api.send.mockResolvedValueOnce(msg(2, 2, { clientMessageId: 'm-client-1' }));
    t.controller.handleEvent({ type: 'ready' });
    await new Promise((r) => setImmediate(r));
    expect(t.api.send).toHaveBeenLastCalledWith('g1', { clientMessageId: 'm-client-1', text: 'hello' });
    expect(useChatStore.getState().pending.g1).toEqual([]);
  });

  it('marks a message the server refused as rejected and does not retry it', async () => {
    const t = setup();
    await t.controller.open('g1');
    t.api.send.mockRejectedValueOnce(
      new ApiError('http', 'archived', { status: 409, problem: { detail: 'archived' } }),
    );
    await t.controller.send('g1', 'hello');
    expect(useChatStore.getState().pending.g1?.[0]?.status).toBe('rejected');
    t.controller.handleEvent({ type: 'ready' });
    expect(t.api.send).toHaveBeenCalledTimes(1);
  });

  it('restores unsent messages after a restart as waiting to send', async () => {
    const pending: PendingMessage = {
      clientMessageId: 'm-old',
      groupId: 'g1',
      text: 'from before',
      createdAt: '2026-12-15T09:00:00Z',
      status: 'failed',
    };
    const t = setup([pending]);
    await t.controller.start('u1');
    expect(t.realtime.start).toHaveBeenCalled();
    expect(useChatStore.getState().pending.g1).toEqual([pending]);
  });

  it('applies pushed messages and asks for a replay when it detects a gap', async () => {
    const t = setup();
    await t.controller.open('g1');
    (t.realtime.resync as jest.Mock).mockClear();
    t.controller.handleEvent({ type: 'message.created', groupId: 'g1', message: msg(2, 2) });
    expect(t.realtime.resync).not.toHaveBeenCalled();
    t.controller.handleEvent({ type: 'message.created', groupId: 'g1', message: msg(4, 4) });
    expect(t.realtime.resync).toHaveBeenCalledWith('g1');
    t.controller.handleEvent({ type: 'sync', groupId: 'g1', messages: [msg(3, 3), msg(4, 4)], rev: 4 });
    expect(Object.keys(chatStore.getChat('g1').messages).sort()).toEqual(['m1', 'm2', 'm3', 'm4']);
    expect(chatStore.getChat('g1').rev).toBe(4);
    expect(t.onInboxChanged).toHaveBeenCalled();
  });

  it('ignores malformed frames', async () => {
    const t = setup();
    await t.controller.open('g1');
    t.controller.handleEvent({ type: 'message.created', groupId: 'g1', message: { id: 'x' } });
    expect(Object.keys(chatStore.getChat('g1').messages)).toEqual(['m1']);
  });

  it('starts over when too much was missed', async () => {
    const t = setup();
    await t.controller.open('g1');
    t.api.history.mockResolvedValueOnce({ messages: [msg(500, 900)], hasMore: true, rev: 900 });
    t.controller.handleEvent({ type: 'resync.required', groupId: 'g1' });
    await new Promise((r) => setImmediate(r));
    expect(Object.keys(chatStore.getChat('g1').messages)).toEqual(['m500']);
    expect(chatStore.getChat('g1').rev).toBe(900);
  });

  it('stops delivering a group the user was removed from', async () => {
    const t = setup();
    await t.controller.open('g1');
    t.controller.handleEvent({ type: 'group.removed', groupId: 'g1' });
    expect(chatStore.getChat('g1').removed).toBe(true);
    expect(t.realtime.unsubscribe).toHaveBeenCalledWith('g1');
  });

  it('marks read only forwards', async () => {
    const t = setup();
    await t.controller.markRead('g1', 5);
    await t.controller.markRead('g1', 5);
    await t.controller.markRead('g1', 3);
    expect(t.api.markRead).toHaveBeenCalledTimes(1);
  });

  it('forgets everything on sign-out', async () => {
    const t = setup();
    await t.controller.start('u1');
    await t.controller.open('g1');
    await t.controller.stop();
    expect(t.realtime.stop).toHaveBeenCalled();
    expect(t.storage.clear).toHaveBeenCalledWith('u1');
    expect(useChatStore.getState().chats).toEqual({});
  });
});
