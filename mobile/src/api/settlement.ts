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

export const PAYMENT_STATUSES = [
  'INITIATED',
  'CLAIMED',
  'CONFIRMED',
  'DISPUTED',
  'CANCELLED',
  'EXPIRED',
] as const;
export const PaymentStatusSchema = z.enum(PAYMENT_STATUSES);
export type PaymentStatus = z.infer<typeof PaymentStatusSchema>;

export const PAYMENT_METHODS = ['UPI', 'CASH', 'BANK_TRANSFER', 'OTHER'] as const;
export type PaymentMethod = (typeof PAYMENT_METHODS)[number];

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
  method: z.enum(PAYMENT_METHODS),
  note: z.string().nullable(),
  status: PaymentStatusSchema,
  /** Our reference inside the UPI link (tr=…). */
  upiTxnRef: z.string().nullable(),
  /** The bank's 12-digit reference the payer typed in, if any. Never verified by the app: the receiver confirms. */
  utr: z.string().nullable(),
  evidenceReceiptId: z.string().nullable(),
  /** INITIATED UPI payments lapse at this time if nobody says they paid. */
  expiresAt: z.string().nullable(),
  recordedBy: MemberRefSchema,
  confirmedBy: MemberRefSchema.nullable(),
  confirmedAt: z.string().nullable(),
  disputeReason: z.string().nullable(),
  closedBy: MemberRefSchema.nullable(),
  closedAt: z.string().nullable(),
  closeReason: z.string().nullable(),
  journalId: z.string().nullable(),
  history: z.array(
    z.object({
      status: PaymentStatusSchema,
      at: z.string(),
      by: MemberRefSchema.nullable(),
      note: z.string().nullable(),
    }),
  ),
  createdAt: z.string(),
  canClaim: z.boolean(),
  canConfirm: z.boolean(),
  canDispute: z.boolean(),
  canCancel: z.boolean(),
  canPayWithUpi: z.boolean(),
});
export type Payment = z.infer<typeof PaymentSchema>;

export const UpiLinkSchema = z.object({
  /** upi://pay?… : opens any UPI app with the payee and amount filled in. */
  uri: z.string().startsWith('upi://pay?'),
  qrPngBase64: z.string(),
  payeeName: z.string(),
  payeeVpa: z.string(),
  amount: money,
  txnRef: z.string(),
  expiresAt: z.string(),
});
export type UpiLink = z.infer<typeof UpiLinkSchema>;

export const UpiIdSchema = z.object({
  upiVpa: z.string().nullable(),
  /** GROUP: set for this group; PROFILE: from the member's own profile. */
  source: z.enum(['GROUP', 'PROFILE']).nullable(),
});
export type UpiId = z.infer<typeof UpiIdSchema>;

export interface RecordPaymentInput {
  /** The plan the user was looking at; the server refuses if it changed meanwhile. */
  settlementId: string;
  stepId: string;
  amount: string;
  method?: Exclude<PaymentMethod, 'UPI'>;
  /** Bank reference, only for bank transfers. */
  utr?: string;
  note?: string;
}

export interface StartUpiInput {
  settlementId: string;
  stepId: string;
  amount: string;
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
    payments: (groupId: string, filter: { status?: PaymentStatus[]; memberId?: string } = {}) => {
      const q = new URLSearchParams();
      if (filter.status?.length) q.set('status', filter.status.join(','));
      if (filter.memberId) q.set('memberId', filter.memberId);
      const qs = q.toString();
      return client.request(`${g(groupId)}/payments${qs ? `?${qs}` : ''}`, {
        schema: z.array(PaymentSchema),
      });
    },
    /** Starts a UPI payment: reserves the amount and returns a payment to open in a UPI app. */
    startUpi: (groupId: string, input: StartUpiInput, idempotencyKey: string) =>
      client.request(`${g(groupId)}/payments/upi`, {
        method: 'POST',
        body: input,
        schema: PaymentSchema,
        idempotencyKey,
      }),
    upiLink: (groupId: string, id: string) =>
      client.request(`${p(groupId, id)}/upi-link`, { schema: UpiLinkSchema }),
    /** "I've paid": optionally with the bank reference (UTR) or a screenshot already uploaded as a receipt. */
    claimPayment: (groupId: string, id: string, input: { utr?: string; evidenceReceiptId?: string } = {}) =>
      client.request(`${p(groupId, id)}/claim`, { method: 'POST', body: input, schema: PaymentSchema }),
    disputePayment: (groupId: string, id: string, reason: string) =>
      client.request(`${p(groupId, id)}/dispute`, {
        method: 'POST',
        body: { reason },
        schema: PaymentSchema,
      }),
    upiId: (groupId: string, memberId: string) =>
      client.request(`${g(groupId)}/members/${encodeURIComponent(memberId)}/upi-id`, { schema: UpiIdSchema }),
    setUpiId: (groupId: string, memberId: string, upiVpa: string) =>
      client.request(`${g(groupId)}/members/${encodeURIComponent(memberId)}/upi-id`, {
        method: 'PUT',
        body: { upiVpa },
        schema: UpiIdSchema,
      }),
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
