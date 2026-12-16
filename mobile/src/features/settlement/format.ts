import type { Payment, Step } from '@/api/settlement';
import { formatMoney } from '@/lib/money';

/** "Yash keeps ₹585.70 of the fund", "Yash pays Kedar ₹4,585.70 from the fund", "Harsh pays Mayur ₹414.28". */
export function describeStep(step: Step, currency: string, meId?: string): string {
  const amount = formatMoney(step.amount, currency);
  const name = (m: { id: string; displayName: string }) => (m.id === meId ? 'You' : m.displayName);
  const verb = (m: { id: string }, you: string, them: string) => (m.id === meId ? you : them);
  if (step.kind === 'RETAIN') {
    return `${name(step.to)} ${verb(step.to, 'keep', 'keeps')} ${amount} of the fund`;
  }
  if (step.kind === 'FUND_PAYOUT') {
    return `${name(step.carriedOutBy)} ${verb(step.carriedOutBy, 'pay', 'pays')} ${name(step.to)} ${amount} from the fund`;
  }
  const from = step.from ?? step.carriedOutBy;
  return `${name(from)} ${verb(from, 'pay', 'pays')} ${name(step.to)} ${amount}`;
}

export const PAYMENT_STATUS: Record<Payment['status'], string> = {
  INITIATED: 'UPI payment started',
  CLAIMED: 'Waiting for confirmation',
  CONFIRMED: 'Confirmed',
  DISPUTED: 'Disputed: an admin decides',
  CANCELLED: 'Withdrawn',
  EXPIRED: 'UPI link expired',
};

export const PAYMENT_METHOD: Record<Payment['method'], string> = {
  UPI: 'UPI',
  CASH: 'Cash',
  BANK_TRANSFER: 'Bank transfer',
  OTHER: 'Other',
};

/** Payments that still hold part of the plan: started, claimed or disputed. */
export const isOpenPayment = (p: Pick<Payment, 'status'>) =>
  p.status === 'INITIATED' || p.status === 'CLAIMED' || p.status === 'DISPUTED';

/**
 * The bank reference (UTR / UPI reference no.) a payer copies from their UPI app: 12 digits, spaces allowed.
 * Empty input is fine (it is optional): returns ''. Invalid: null.
 */
export function normalizeUtr(input: string): string | null {
  const t = input.replace(/\s+/g, '');
  if (t === '') return '';
  return /^\d{12}$/.test(t) ? t : null;
}

/** A UPI ID such as name@okaxis. Empty is allowed (removes it). Invalid: null. */
export function normalizeVpa(input: string): string | null {
  const t = input.trim().toLowerCase();
  if (t === '') return '';
  return /^[a-z0-9._-]{2,256}@[a-z][a-z0-9.-]{1,64}$/.test(t) ? t : null;
}

/** A typed amount, if it is a valid payment for this step: above zero, at most two decimals, at most what is due. */
export function validPartialAmount(input: string, due: string): string | null {
  const t = input.trim().replace(/,/g, '');
  if (!/^\d+(\.\d{1,2})?$/.test(t)) return null;
  const toPaise = (s: string) => {
    const [i = '0', f = ''] = s.split('.');
    return BigInt(i) * 100n + BigInt((f + '00').slice(0, 2));
  };
  const v = toPaise(t);
  if (v <= 0n || v > toPaise(due)) return null;
  return t;
}
