import { z } from 'zod';

import type { ApiClient } from './client';
import { MemberRefSchema } from './finance';

const money = z.string().regex(/^-?\d+(\.\d{1,2})?$/);

export const StepSchema = z.object({
  id: z.string(),
  /** RETAIN: the fund holder keeps this much of the fund; FUND_PAYOUT: paid from the fund; TRANSFER: member to member. */
  kind: z.enum(['RETAIN', 'FUND_PAYOUT', 'TRANSFER']),
  /** null: from the common fund. */
  from: MemberRefSchema.nullable(),
  to: MemberRefSchema,
  amount: money,
  /** Who hands over the money: the payer, or the fund holder for fund money. */
  carriedOutBy: MemberRefSchema,
  mine: z.boolean(),
});
export type Step = z.infer<typeof StepSchema>;

export const SettlementSchema = z.object({
  id: z.string(),
  planVersion: z.number(),
  basedOnLedgerSeq: z.number(),
  status: z.enum(['PROVISIONAL', 'PUBLISHED', 'SUPERSEDED', 'COMPLETED']),
  algorithm: z.string(),
  currency: z.string(),
  custodian: MemberRefSchema.nullable(),
  fundBalance: money,
  fundRemaining: money,
  totals: z.object({ receivable: money, payable: money, fund: money }),
  steps: z.array(StepSchema),
  balances: z.array(z.object({ member: MemberRefSchema, ledgerNet: money, outstanding: money })),
  reserved: z.array(
    z.object({ paymentId: z.string(), from: MemberRefSchema.nullable(), to: MemberRefSchema, amount: money }),
  ),
  complete: z.boolean(),
  seesEverything: z.boolean(),
  createdAt: z.string(),
  publishedAt: z.string().nullable(),
});
export type Settlement = z.infer<typeof SettlementSchema>;

export const PaymentSchema = z.object({
  id: z.string(),
  settlementId: z.string(),
  planVersion: z.number(),
  stepId: z.string(),
  kind: z.string(),
  from: MemberRefSchema.nullable(),
  to: MemberRefSchema,
  carriedOutBy: MemberRefSchema,
  amount: money,
  currency: z.string(),
  note: z.string().nullable(),
  status: z.enum(['CLAIMED', 'CONFIRMED', 'CANCELLED']),
  recordedBy: MemberRefSchema,
  confirmedBy: MemberRefSchema.nullable(),
  confirmedAt: z.string().nullable(),
  cancelledBy: MemberRefSchema.nullable(),
  cancelledAt: z.string().nullable(),
  cancelReason: z.string().nullable(),
  journalId: z.string().nullable(),
  createdAt: z.string(),
  canConfirm: z.boolean(),
  canCancel: z.boolean(),
});
export type Payment = z.infer<typeof PaymentSchema>;

export interface RecordPaymentInput {
  /** The plan the user was looking at; the server refuses if it changed meanwhile. */
  settlementId: string;
  stepId: string;
  amount: string;
  note?: string;
}

export function settlementApi(client: ApiClient) {
  const g = (groupId: string) => `/groups/${encodeURIComponent(groupId)}`;
  const p = (groupId: string, id: string) => `${g(groupId)}/payments/${encodeURIComponent(id)}`;
  return {
    current: (groupId: string) =>
      client.request(`${g(groupId)}/settlements/current`, { schema: SettlementSchema }),
    publish: (groupId: string, settlementId: string) =>
      client.request(`${g(groupId)}/settlements/${encodeURIComponent(settlementId)}/publish`, {
        method: 'POST',
        body: {},
        schema: SettlementSchema,
      }),
    check: (groupId: string, settlementId: string) =>
      client.request(`${g(groupId)}/settlements/${encodeURIComponent(settlementId)}/check`, {
        schema: z.object({ settlementId: z.string(), reproducible: z.boolean() }),
      }),
    payments: (groupId: string) =>
      client.request(`${g(groupId)}/payments`, { schema: z.array(PaymentSchema) }),
    /** Safe to retry with the same key: the payment is recorded once. */
    recordPayment: (groupId: string, input: RecordPaymentInput, idempotencyKey: string) =>
      client.request(`${g(groupId)}/payments`, {
        method: 'POST',
        body: input,
        schema: PaymentSchema,
        idempotencyKey,
      }),
    confirmPayment: (groupId: string, id: string) =>
      client.request(`${p(groupId, id)}/confirm`, { method: 'POST', body: {}, schema: PaymentSchema }),
    cancelPayment: (groupId: string, id: string, reason?: string) =>
      client.request(`${p(groupId, id)}/cancel`, {
        method: 'POST',
        body: reason ? { reason } : {},
        schema: PaymentSchema,
      }),
  };
}
