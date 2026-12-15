import { z } from 'zod';

import type { ApiClient } from './client';

export const MessageKindSchema = z.enum([
  'USER_TEXT',
  'USER_ATTACHMENT',
  'AI_PROPOSAL',
  'AI_CLARIFICATION',
  'SYSTEM_TRANSACTION',
  'SYSTEM_PAYMENT',
  'SYSTEM_EVENT',
]);
export type MessageKind = z.infer<typeof MessageKindSchema>;

export const MessageSchema = z.object({
  id: z.string(),
  groupId: z.string(),
  /** Position in the conversation (1, 2, 3, ...). */
  seq: z.number(),
  /** Group-wide change counter at this message's latest change: a higher rev is a newer version. */
  rev: z.number(),
  clientMessageId: z.string().nullable(),
  /** Null for messages from TripLedger itself. */
  senderMemberId: z.string().nullable(),
  // Unknown kinds from a newer server degrade to a generic bubble instead of failing the whole page.
  kind: z.union([MessageKindSchema, z.string()]),
  text: z.string().nullable(),
  replyToMessageId: z.string().nullable(),
  attachments: z.array(z.unknown()),
  edited: z.boolean(),
  editedAt: z.string().nullable(),
  deleted: z.boolean(),
  createdAt: z.string(),
  updatedAt: z.string(),
});
export type Message = z.infer<typeof MessageSchema>;

export const MessagePageSchema = z.object({
  messages: z.array(MessageSchema),
  hasMore: z.boolean(),
  /** The group's change counter when the page was read: resume real-time updates from here. */
  rev: z.number(),
});
export type MessagePage = z.infer<typeof MessagePageSchema>;

export const InboxEntrySchema = z.object({
  groupId: z.string(),
  groupName: z.string(),
  readOnly: z.boolean(),
  memberCount: z.number(),
  myMemberId: z.string(),
  lastMessage: MessageSchema.nullable(),
  unreadCount: z.number(),
  activityAt: z.string(),
});
export type InboxEntry = z.infer<typeof InboxEntrySchema>;

export const EditEntrySchema = z.object({ text: z.string(), editedAt: z.string() });

/** Max message length, in characters (the server counts code points). */
export const MAX_MESSAGE_LENGTH = 4000;

export function chatApi(client: ApiClient) {
  const m = (groupId: string) => `/groups/${encodeURIComponent(groupId)}/messages`;
  const one = (groupId: string, id: string) => `${m(groupId)}/${encodeURIComponent(id)}`;
  return {
    inbox: () => client.request('/chats', { schema: z.array(InboxEntrySchema) }),
    /** Newest page, or the page before {@code beforeSeq}; messages in ascending order. */
    history: (groupId: string, opts: { beforeSeq?: number; limit?: number } = {}) =>
      client.request(`${m(groupId)}${query(opts)}`, { schema: MessagePageSchema }),
    /** Everything created or changed since {@code afterRev}. */
    changes: (groupId: string, afterRev: number, limit = 200) =>
      client.request(`${m(groupId)}${query({ afterRev, limit })}`, { schema: MessagePageSchema }),
    /** Safe to retry with the same clientMessageId: the server stores the message once. */
    send: (groupId: string, input: { clientMessageId: string; text: string; replyToMessageId?: string }) =>
      client.request(m(groupId), { method: 'POST', body: input, schema: MessageSchema }),
    edit: (groupId: string, id: string, text: string) =>
      client.request(one(groupId, id), { method: 'PATCH', body: { text }, schema: MessageSchema }),
    remove: (groupId: string, id: string) =>
      client.request(one(groupId, id), { method: 'DELETE', schema: MessageSchema }),
    editHistory: (groupId: string, id: string) =>
      client.request(`${one(groupId, id)}/history`, { schema: z.array(EditEntrySchema) }),
    markRead: (groupId: string, seq: number) =>
      client.request(`${m(groupId)}/read`, {
        method: 'POST',
        body: { seq },
        schema: z.object({ lastReadSeq: z.number() }),
      }),
  };
}

function query(params: Record<string, number | undefined>): string {
  const parts = Object.entries(params)
    .filter(([, v]) => v !== undefined)
    .map(([k, v]) => `${k}=${encodeURIComponent(String(v))}`);
  return parts.length ? `?${parts.join('&')}` : '';
}
