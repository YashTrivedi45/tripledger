import type { Message } from '@/api/chat';

export function msg(seq: number, rev: number, over: Partial<Message> = {}): Message {
  return {
    id: `m${seq}`,
    groupId: 'g1',
    seq,
    rev,
    clientMessageId: `c-${seq}-xxxxxxxx`,
    senderMemberId: 'mem-ankit',
    kind: 'USER_TEXT',
    text: `message ${seq}`,
    replyToMessageId: null,
    attachments: [],
    edited: false,
    editedAt: null,
    deleted: false,
    createdAt: '2026-12-15T10:00:00Z',
    updatedAt: '2026-12-15T10:00:00Z',
    ...over,
  };
}
