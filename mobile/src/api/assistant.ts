import { z } from 'zod';

import type { ApiClient } from './client';

/** Money travels as a decimal string ("1200.00"), never as a JS number. */
const money = z.string().regex(/^-?\d+(\.\d{1,2})?$/);

const PersonSchema = z.object({ id: z.string().nullable(), displayName: z.string() });

export const ExtractionStatusSchema = z.enum([
  'PENDING',
  'ASKING',
  'PROPOSED',
  'ACCEPTED',
  'REJECTED',
  'CANCELLED',
  'UNSUPPORTED',
  'IGNORED',
  'SKIPPED',
  'FAILED',
]);
export type ExtractionStatus = z.infer<typeof ExtractionStatusSchema>;

const QuestionSchema = z.object({
  key: z.string(),
  text: z.string(),
  options: z.array(z.object({ label: z.string(), value: z.string() })),
  freeText: z.boolean(),
});

const ProposalSchema = z.object({
  kind: z.enum(['EXPENSE', 'CONTRIBUTION']),
  amount: money,
  currency: z.string(),
  description: z.string().nullable(),
  category: z.string().nullable(),
  expenseDate: z.string().nullable(),
  splitType: z.string().nullable(),
  payers: z.array(z.object({ memberId: z.string().nullable(), displayName: z.string(), amount: money })),
  participants: z.array(PersonSchema),
  splitValues: z.record(z.string(), z.string()),
  contributor: PersonSchema.nullable(),
  method: z.string().nullable(),
  reference: z.string().nullable(),
});
export type Proposal = z.infer<typeof ProposalSchema>;

export const ExtractionSchema = z.object({
  id: z.string(),
  messageId: z.string(),
  cardMessageId: z.string().nullable(),
  index: z.number(),
  // Unknown statuses from a newer server are treated as closed.
  status: z.union([ExtractionStatusSchema, z.string()]),
  speaker: PersonSchema,
  question: QuestionSchema.nullable(),
  proposal: ProposalSchema.nullable(),
  checkNeeded: z.boolean(),
  reasonCode: z.string().nullable(),
  note: z.string().nullable(),
  result: z
    .object({ type: z.string(), id: z.string(), recorded: z.boolean().nullable().optional() })
    .nullable(),
  actions: z.object({ answer: z.boolean(), confirm: z.boolean(), reject: z.boolean() }),
  createdAt: z.string(),
  updatedAt: z.string(),
});
export type Extraction = z.infer<typeof ExtractionSchema>;

/** Changes made before confirming; only the fields set are sent. */
export interface ProposalEdits {
  amount?: string;
  description?: string;
}

export function assistantApi(client: ApiClient) {
  const base = (groupId: string) => `/groups/${encodeURIComponent(groupId)}/extractions`;
  const one = (groupId: string, id: string) => `${base(groupId)}/${encodeURIComponent(id)}`;
  return {
    list: (groupId: string) => client.request(base(groupId), { schema: z.array(ExtractionSchema) }),
    answer: (groupId: string, id: string, value: string) =>
      client.request(`${one(groupId, id)}/answer`, {
        method: 'POST',
        body: { value },
        schema: ExtractionSchema,
      }),
    /** Safe to tap twice: the server records the proposal once. */
    confirm: (groupId: string, id: string, edits?: ProposalEdits) =>
      client.request(`${one(groupId, id)}/confirm`, {
        method: 'POST',
        body: edits ?? {},
        schema: ExtractionSchema,
      }),
    reject: (groupId: string, id: string) =>
      client.request(`${one(groupId, id)}/reject`, { method: 'POST', body: {}, schema: ExtractionSchema }),
  };
}

/** The extraction whose latest card is this chat message, if any: older cards of the same extraction show no buttons. */
export function cardsByMessage(extractions: readonly Extraction[]): Map<string, Extraction> {
  const map = new Map<string, Extraction>();
  for (const x of extractions) {
    if (x.cardMessageId) map.set(x.cardMessageId, x);
  }
  return map;
}

/** A plain amount the server accepts: positive, at most 2 decimals. */
export function isAmount(text: string): boolean {
  return /^\d{1,9}(\.\d{1,2})?$/.test(text.trim()) && Number(text) > 0;
}
