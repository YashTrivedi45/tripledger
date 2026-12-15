import { Decimal } from 'decimal.js';

import type { Category, ExpenseInput, SourceInput, SplitType } from '@/api/finance';
import { parseAmountInput } from '@/lib/money';

/**
 * Pure logic of the expense form: turns what was typed into an API request, or says what is missing. The server
 * re-checks everything and computes the split; this only catches mistakes early and keeps the request stable.
 */

export type PayerMode = 'MEMBER' | 'FUND' | 'FUND_AND_MEMBER';

export interface ExpenseForm {
  clientRef: string;
  description: string;
  amount: string;
  category: Category;
  expenseDate: string;
  payerMode: PayerMode;
  /** The paying member (MEMBER and FUND_AND_MEMBER). */
  payerId: string | null;
  /** FUND_AND_MEMBER: how much came from the fund; the payer covers the rest. */
  fundPart: string;
  splitType: SplitType;
  participantIds: string[];
  /** EXACT amounts, PERCENTAGE values or SHARES weights by member id (participants only). */
  values: Record<string, string>;
}

export type FormErrors = Partial<
  Record<'description' | 'amount' | 'payer' | 'fundPart' | 'split' | 'date', string>
>;

export function emptyForm(
  clientRef: string,
  today: string,
  defaults: Partial<ExpenseForm> = {},
): ExpenseForm {
  return {
    clientRef,
    description: '',
    amount: '',
    category: 'MISC',
    expenseDate: today,
    payerMode: 'MEMBER',
    payerId: null,
    fundPart: '',
    splitType: 'EQUAL',
    participantIds: [],
    values: {},
    ...defaults,
  };
}

const DATE = /^\d{4}-\d{2}-\d{2}$/;

export function validate(form: ExpenseForm): FormErrors {
  const errors: FormErrors = {};
  if (!form.description.trim()) errors.description = 'Say what it was for';
  else if (form.description.trim().length > 200) errors.description = 'Keep it under 200 characters';
  const amount = parseAmountInput(form.amount);
  if (!amount) errors.amount = 'Enter an amount like 1250 or 1250.50';
  if (!DATE.test(form.expenseDate)) errors.date = 'Use YYYY-MM-DD';
  if (form.payerMode !== 'FUND' && !form.payerId) errors.payer = 'Choose who paid';
  if (form.payerMode === 'FUND_AND_MEMBER' && amount) {
    const part = parseAmountInput(form.fundPart);
    if (!part) errors.fundPart = 'How much came from the fund?';
    else if (new Decimal(part).gte(amount))
      errors.fundPart = 'Less than the total (the rest is paid personally)';
  }
  if (form.participantIds.length === 0) errors.split = 'Choose who shares it';
  else if (amount) {
    const splitError = checkValues(form, amount);
    if (splitError) errors.split = splitError;
  }
  return errors;
}

function checkValues(form: ExpenseForm, amount: string): string | null {
  if (form.splitType === 'EQUAL') return null;
  let sum = new Decimal(0);
  for (const id of form.participantIds) {
    const raw = (form.values[id] ?? '').replace(/[,\s₹%]/g, '');
    if (!/^\d+(\.\d{1,2})?$/.test(raw)) return 'Fill in a number for everyone';
    sum = sum.plus(raw);
  }
  if (form.splitType === 'EXACT' && !sum.eq(amount)) {
    return `Amounts add up to ${sum.toFixed(2)}, not ${amount}`;
  }
  if (form.splitType === 'PERCENTAGE' && !sum.eq(100))
    return `Percentages add up to ${sum.toString()}, not 100`;
  if (form.splitType === 'SHARES' && sum.lte(0)) return 'Give at least one person a share';
  return null;
}

export function isValid(form: ExpenseForm): boolean {
  return Object.keys(validate(form)).length === 0;
}

/** The request for the form, or null while something required is missing. */
export function toInput(form: ExpenseForm): ExpenseInput | null {
  if (!isValid(form)) return null;
  const amount = parseAmountInput(form.amount)!;
  const input: ExpenseInput = {
    clientRef: form.clientRef,
    fundingSources: sources(form, amount),
    amount,
    category: form.category,
    description: form.description.trim(),
    expenseDate: form.expenseDate,
    splitType: form.splitType,
    participantIds: form.participantIds,
  };
  if (form.splitType !== 'EQUAL') {
    input.splitValues = Object.fromEntries(
      form.participantIds.map((id) => [id, (form.values[id] ?? '').replace(/[,\s₹%]/g, '')]),
    );
  }
  return input;
}

function sources(form: ExpenseForm, amount: string): SourceInput[] {
  switch (form.payerMode) {
    case 'FUND':
      return [{ type: 'FUND' }];
    case 'MEMBER':
      return [{ type: 'MEMBER', memberId: form.payerId! }];
    case 'FUND_AND_MEMBER': {
      const part = parseAmountInput(form.fundPart)!;
      return [
        { type: 'FUND', amount: part },
        { type: 'MEMBER', memberId: form.payerId!, amount: new Decimal(amount).minus(part).toFixed(2) },
      ];
    }
  }
}

/** Pre-fills the form from an existing expense (for a correction). */
export function fromExpense(
  clientRef: string,
  e: {
    description: string;
    amount: string;
    category: string;
    expenseDate: string;
    splitType: string;
    splitValues: Record<string, string>;
    fundingSources: { type: 'FUND' | 'MEMBER'; member: { id: string } | null; amount: string }[];
    splits: { member: { id: string } }[];
  },
): ExpenseForm {
  const fund = e.fundingSources.find((s) => s.type === 'FUND');
  const person = e.fundingSources.find((s) => s.type === 'MEMBER');
  const payerMode: PayerMode = fund && person ? 'FUND_AND_MEMBER' : fund ? 'FUND' : 'MEMBER';
  return {
    clientRef,
    description: e.description,
    amount: e.amount,
    category: (e.category as Category) ?? 'MISC',
    expenseDate: e.expenseDate,
    payerMode,
    payerId: person?.member?.id ?? null,
    fundPart: fund && person ? fund.amount : '',
    splitType: (e.splitType as SplitType) ?? 'EQUAL',
    participantIds: e.splits.map((s) => s.member.id),
    values: { ...e.splitValues },
  };
}

export const CATEGORY_LABELS: Record<Category, string> = {
  ACCOMMODATION: 'Stay',
  FOOD: 'Food',
  TRANSPORT: 'Transport',
  ACTIVITY: 'Activity',
  SHOPPING: 'Shopping',
  FUEL: 'Fuel',
  TICKETS: 'Tickets',
  MISC: 'Other',
};

export const SPLIT_LABELS: Record<SplitType, string> = {
  EQUAL: 'Equally',
  EXACT: 'Amounts',
  PERCENTAGE: '%',
  SHARES: 'Shares',
};

export const STATUS_LABELS: Record<string, string> = {
  PROPOSED: 'Waiting for confirmation',
  CONFIRMED: 'Confirmed',
  REJECTED: 'Rejected',
  REVERSED: 'Cancelled',
  SUPERSEDED: 'Corrected',
};

/** "Kedar", "the fund", or "the fund + Yash" for an expense's payers. */
export function payerLabel(sources: { type: string; member: { displayName: string } | null }[]): string {
  return sources
    .map((s) => (s.type === 'FUND' ? 'the fund' : (s.member?.displayName ?? 'someone')))
    .join(' + ');
}
