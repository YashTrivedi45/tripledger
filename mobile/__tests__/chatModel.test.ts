import {
  applyLive,
  applySync,
  emptyChat,
  loadLatest,
  loadOlder,
  newestSeq,
  ordered,
} from '@/features/chat/model';

import { msg } from '../test-utils/chatData';

describe('chat model', () => {
  const base = loadLatest({ messages: [msg(3, 3), msg(4, 4)], hasMore: true, rev: 4 });

  it('applies contiguous live changes and advances the resume point', () => {
    const { chat, gap } = applyLive(base, msg(5, 5));
    expect(gap).toBe(false);
    expect(chat.rev).toBe(5);
    expect(ordered(chat).map((m) => m.seq)).toEqual([3, 4, 5]);
    expect(newestSeq(chat)).toBe(5);
  });

  it('keeps one copy of a message seen twice, in its newest version', () => {
    const edited = msg(4, 5, { text: 'edited', edited: true });
    let chat = applyLive(base, edited).chat;
    // The older version arrives late (e.g. a replay): it must not win.
    chat = applyLive(chat, msg(4, 4)).chat;
    expect(ordered(chat)).toHaveLength(2);
    expect(chat.messages.m4?.text).toBe('edited');
  });

  it('reports a gap instead of skipping missed changes', () => {
    const { chat, gap } = applyLive(base, msg(7, 7));
    expect(gap).toBe(true);
    expect(chat.rev).toBe(4); // resume from 4 so 5 and 6 are replayed
    expect(chat.messages.m7).toBeDefined();
    const synced = applySync(chat, [msg(5, 5), msg(6, 6), msg(7, 7)], 7);
    expect(synced.rev).toBe(7);
    expect(ordered(synced).map((m) => m.seq)).toEqual([3, 4, 5, 6, 7]);
  });

  it('ignores changes to old messages that are not loaded, but applies them once loaded', () => {
    const deletedOld = msg(1, 5, { deleted: true, text: null });
    const { chat } = applyLive(base, deletedOld);
    expect(chat.messages.m1).toBeUndefined();
    expect(chat.rev).toBe(5);
    const older = loadOlder(chat, {
      messages: [msg(1, 5, { deleted: true, text: null }), msg(2, 2)],
      hasMore: false,
      rev: 5,
    });
    expect(ordered(older).map((m) => m.seq)).toEqual([1, 2, 3, 4]);
    expect(older.hasMoreBefore).toBe(false);
    expect(older.oldestSeq).toBe(1);
  });

  it('does nothing for a conversation that is not loaded', () => {
    expect(applyLive(emptyChat, msg(1, 1)).chat).toBe(emptyChat);
    expect(applySync(emptyChat, [msg(1, 1)], 1)).toBe(emptyChat);
  });
});
