import { Decimal } from 'decimal.js';

/**
 * Display helpers for money. Amounts travel as decimal strings ("5000.00") and are never converted to
 * JavaScript numbers. The server is authoritative for every calculation; the app only formats.
 */

const SYMBOLS: Record<string, string> = { INR: '₹', USD: '$', EUR: '€', GBP: '£' };

export interface FormatMoneyOptions {
  /** Show "+" for positive amounts (useful for balances). */
  signed?: boolean;
  /** Hide ".00" for whole amounts. */
  compactWhole?: boolean;
}

/** Formats "1234567.5" as "₹12,34,567.50" (Indian digit grouping for INR, western otherwise). */
export function formatMoney(amount: string, currency = 'INR', opts: FormatMoneyOptions = {}): string {
  const value = new Decimal(amount);
  const negative = value.isNegative() && !value.isZero();
  const fixed = value.abs().toFixed(2, Decimal.ROUND_HALF_EVEN);
  const [intPart = '0', fraction = '00'] = fixed.split('.');
  const grouped = currency === 'INR' ? groupIndian(intPart) : groupWestern(intPart);
  const symbol = SYMBOLS[currency] ?? `${currency} `;
  const body = opts.compactWhole && fraction === '00' ? grouped : `${grouped}.${fraction}`;
  const sign = negative ? '-' : opts.signed && !value.isZero() ? '+' : '';
  return `${sign}${symbol}${body}`;
}

function groupWestern(digits: string): string {
  return digits.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
}

function groupIndian(digits: string): string {
  if (digits.length <= 3) return digits;
  const last3 = digits.slice(-3);
  const rest = digits.slice(0, -3).replace(/\B(?=(\d{2})+(?!\d))/g, ',');
  return `${rest},${last3}`;
}

/** Validates user input for an amount field: positive, at most 2 decimals. Returns the normalized string. */
export function parseAmountInput(input: string): string | null {
  const trimmed = input.replace(/[,\s₹]/g, '');
  if (!/^\d+(\.\d{1,2})?$/.test(trimmed)) return null;
  const value = new Decimal(trimmed);
  if (value.lte(0)) return null;
  return value.toFixed(2);
}
