import { z } from 'zod';

import type { ApiClient } from './client';

/** Money travels as a decimal string ("5000.00"), never as a JS number. */
const money = z.string().regex(/^-?\d+(\.\d{1,2})?$/);
const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);

export const MemberRefSchema = z.object({ id: z.string(), displayName: z.string(), removed: z.boolean() });
export type MemberRef = z.infer<typeof MemberRefSchema>;

export const ExpenseStatusSchema = z.enum(['PROPOSED', 'CONFIRMED', 'REJECTED', 'REVERSED', 'SUPERSEDED']);
export type ExpenseStatus = z.infer<typeof ExpenseStatusSchema>;

export const CATEGORIES = [
  'ACCOMMODATION',
  'FOOD',
  'TRANSPORT',
  'ACTIVITY',
  'SHOPPING',
  'FUEL',
  'TICKETS',
  'MISC',
] as const;
export type Category = (typeof CATEGORIES)[number];

export const SPLIT_TYPES = ['EQUAL', 'EXACT', 'PERCENTAGE', 'SHARES'] as const;
export type SplitType = (typeof SPLIT_TYPES)[number];

export type ExpenseAction = 'CONFIRM' | 'REJECT' | 'CORRECT' | 'REVERSE';
export type ContributionAction = 'CONFIRM' | 'REJECT' | 'REVERSE';

const SourceSchema = z.object({
  type: z.enum(['FUND', 'MEMBER']),
  member: MemberRefSchema.nullable(),
  amount: money,
});
const ShareSchema = z.object({ member: MemberRefSchema, amount: money });

export const ExpenseSchema = z.object({
  id: z.string(),
  status: ExpenseStatusSchema,
  amount: money,
  currency: z.string(),
  category: z.string(),
  description: z.string(),
  expenseDate: isoDate,
  splitType: z.string(),
  splitValues: z.record(z.string(), z.string()),
  fundingSources: z.array(SourceSchema),
  splits: z.array(ShareSchema),
  channel: z.string().nullable(),
  proposedBy: MemberRefSchema.nullable(),
  confirmedBy: MemberRefSchema.nullable(),
  confirmedAt: z.string().nullable(),
  closedBy: MemberRefSchema.nullable(),
  closedAt: z.string().nullable(),
  closeReason: z.string().nullable(),
  supersedesExpenseId: z.string().nullable(),
  supersededByExpenseId: z.string().nullable(),
  awaiting: z.array(MemberRefSchema),
  actions: z.array(z.string()),
  createdAt: z.string(),
  updatedAt: z.string(),
  version: z.number(),
});
export type Expense = z.infer<typeof ExpenseSchema>;

export const PreviewSchema = z.object({
  amount: money,
  category: z.string(),
  description: z.string(),
  expenseDate: isoDate,
  splitType: z.string(),
  fundingSources: z.array(SourceSchema),
  splits: z.array(ShareSchema),
});
export type Preview = z.infer<typeof PreviewSchema>;

export const ContributionSchema = z.object({
  id: z.string(),
  status: z.enum(['PROPOSED', 'CONFIRMED', 'REJECTED', 'REVERSED']),
  member: MemberRefSchema,
  amount: money,
  currency: z.string(),
  method: z.string(),
  reference: z.string().nullable(),
  note: z.string().nullable(),
  proposedBy: MemberRefSchema.nullable(),
  confirmedBy: MemberRefSchema.nullable(),
  confirmedAt: z.string().nullable(),
  closedBy: MemberRefSchema.nullable(),
  closedAt: z.string().nullable(),
  closeReason: z.string().nullable(),
  awaiting: z.array(MemberRefSchema),
  actions: z.array(z.string()),
  createdAt: z.string(),
  updatedAt: z.string(),
  version: z.number(),
});
export type Contribution = z.infer<typeof ContributionSchema>;

export const FundSchema = z.object({
  enabled: z.boolean(),
  custodian: MemberRefSchema.nullable(),
  targetPerMember: money.nullable(),
  expected: money.nullable(),
  collected: money,
  spent: money,
  balance: money,
  pending: money,
  perMember: z.array(
    z.object({ member: MemberRefSchema, contributed: money, pending: money, remaining: money.nullable() }),
  ),
});
export type Fund = z.infer<typeof FundSchema>;

export const FundTransactionSchema = z.object({
  id: z.string(),
  type: z.string(),
  amount: money,
  balanceAfter: money,
  member: MemberRefSchema.nullable(),
  sourceType: z.string().nullable(),
  sourceId: z.string().nullable(),
  description: z.string().nullable(),
  occurredAt: z.string(),
});
export type FundTransaction = z.infer<typeof FundTransactionSchema>;

export const BalanceSchema = z.object({
  member: MemberRefSchema,
  paidPersonally: money,
  contributed: money,
  share: money,
  settled: money,
  /** > 0: the group owes this member; < 0: they owe the group. */
  net: money,
});
export type Balance = z.infer<typeof BalanceSchema>;

const TotalsSchema = z.object({
  totalExpenses: money,
  totalPaidPersonally: money,
  fundCollected: money,
  fundSpent: money,
  fundBalance: money,
  totalShares: money,
  totalReceivable: money,
  totalPayable: money,
  ok: z.boolean(),
});

export const BalancesSchema = z.object({
  members: z.array(BalanceSchema),
  /** False when you may only see your own row. */
  complete: z.boolean(),
  fundBalance: money,
  ledgerSeq: z.number(),
  /** Group-wide sums; every member sees them. */
  totals: TotalsSchema,
});
export type Balances = z.infer<typeof BalancesSchema>;

export const ReconciliationSchema = z.object({
  figures: TotalsSchema,
  registerExpenses: money,
  registerContributions: money,
  projectedFund: money,
  projectionMatches: z.boolean(),
  ok: z.boolean(),
  ledgerSeq: z.number(),
});
export type Reconciliation = z.infer<typeof ReconciliationSchema>;

export const PendingSchema = z.object({
  expenses: z.array(ExpenseSchema),
  contributions: z.array(ContributionSchema),
});

export const GroupSummarySchema = z.object({
  groupId: z.string(),
  name: z.string(),
  currency: z.string(),
  readOnly: z.boolean(),
  net: money,
  awaitingMe: z.number(),
});
export type GroupSummary = z.infer<typeof GroupSummarySchema>;

export interface SourceInput {
  type: 'MEMBER' | 'FUND';
  memberId?: string;
  amount?: string;
}

export interface ExpenseInput {
  clientRef: string;
  fundingSources: SourceInput[];
  amount: string;
  category: Category;
  description: string;
  expenseDate: string;
  splitType: SplitType;
  /** Omit for everyone currently in the group. */
  participantIds?: string[];
  splitValues?: Record<string, string>;
}

export interface ContributionInput {
  clientRef: string;
  memberId?: string;
  amount: string;
  method: 'UPI' | 'CASH' | 'BANK' | 'OTHER';
  reference?: string;
  note?: string;
}

export function financeApi(client: ApiClient) {
  const g = (groupId: string) => `/groups/${encodeURIComponent(groupId)}`;
  const e = (groupId: string, id: string) => `${g(groupId)}/expenses/${encodeURIComponent(id)}`;
  const c = (groupId: string, id: string) => `${g(groupId)}/contributions/${encodeURIComponent(id)}`;
  const reasonBody = (reason?: string) => (reason ? { reason } : {});
  return {
    summary: () => client.request('/finance/me', { schema: z.array(GroupSummarySchema) }),
    expenses: (groupId: string, status?: ExpenseStatus[]) =>
      client.request(`${g(groupId)}/expenses${status?.length ? `?status=${status.join(',')}` : ''}`, {
        schema: z.array(ExpenseSchema),
      }),
    expense: (groupId: string, id: string) => client.request(e(groupId, id), { schema: ExpenseSchema }),
    preview: (groupId: string, input: ExpenseInput) =>
      client.request(`${g(groupId)}/expenses/preview`, {
        method: 'POST',
        body: input,
        schema: PreviewSchema,
      }),
    /** Safe to retry with the same key and clientRef: the server records the expense once. */
    createExpense: (groupId: string, input: ExpenseInput, idempotencyKey: string) =>
      client.request(`${g(groupId)}/expenses`, {
        method: 'POST',
        body: input,
        schema: ExpenseSchema,
        idempotencyKey,
      }),
    confirmExpense: (groupId: string, id: string) =>
      client.request(`${e(groupId, id)}/confirm`, { method: 'POST', body: {}, schema: ExpenseSchema }),
    rejectExpense: (groupId: string, id: string, reason?: string) =>
      client.request(`${e(groupId, id)}/reject`, {
        method: 'POST',
        body: reasonBody(reason),
        schema: ExpenseSchema,
      }),
    reverseExpense: (groupId: string, id: string, reason: string) =>
      client.request(`${e(groupId, id)}/reverse`, {
        method: 'POST',
        body: { reason },
        schema: ExpenseSchema,
      }),
    correctExpense: (
      groupId: string,
      id: string,
      expense: ExpenseInput,
      reason: string,
      idempotencyKey: string,
    ) =>
      client.request(`${e(groupId, id)}/corrections`, {
        method: 'POST',
        body: { expense, reason },
        schema: ExpenseSchema,
        idempotencyKey,
      }),
    fund: (groupId: string) => client.request(`${g(groupId)}/fund`, { schema: FundSchema }),
    fundTransactions: (groupId: string) =>
      client.request(`${g(groupId)}/fund/transactions`, { schema: z.array(FundTransactionSchema) }),
    contributions: (groupId: string) =>
      client.request(`${g(groupId)}/contributions`, { schema: z.array(ContributionSchema) }),
    createContribution: (groupId: string, input: ContributionInput, idempotencyKey: string) =>
      client.request(`${g(groupId)}/contributions`, {
        method: 'POST',
        body: input,
        schema: ContributionSchema,
        idempotencyKey,
      }),
    confirmContribution: (groupId: string, id: string) =>
      client.request(`${c(groupId, id)}/confirm`, { method: 'POST', body: {}, schema: ContributionSchema }),
    rejectContribution: (groupId: string, id: string, reason?: string) =>
      client.request(`${c(groupId, id)}/reject`, {
        method: 'POST',
        body: reasonBody(reason),
        schema: ContributionSchema,
      }),
    reverseContribution: (groupId: string, id: string, reason: string) =>
      client.request(`${c(groupId, id)}/reverse`, {
        method: 'POST',
        body: { reason },
        schema: ContributionSchema,
      }),
    balances: (groupId: string) => client.request(`${g(groupId)}/balances`, { schema: BalancesSchema }),
    reconciliation: (groupId: string) =>
      client.request(`${g(groupId)}/reconciliation`, { schema: ReconciliationSchema }),
    pending: (groupId: string) => client.request(`${g(groupId)}/pending`, { schema: PendingSchema }),
  };
}

export type FinanceApi = ReturnType<typeof financeApi>;
