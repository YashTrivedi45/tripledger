/** Labels for expense categories as the server names them. */
const CATEGORY_LABELS: Record<string, string> = {
  ACCOMMODATION: 'Stay',
  FOOD: 'Food',
  TRANSPORT: 'Transport',
  ACTIVITY: 'Activities',
  SHOPPING: 'Shopping',
  FUEL: 'Fuel',
  TICKETS: 'Tickets',
  MISC: 'Other',
  OTHER: 'Other',
};

export function categoryLabel(category: string): string {
  return CATEGORY_LABELS[category] ?? category.charAt(0) + category.slice(1).toLowerCase();
}

/** Share of the total, as a whole percentage, for the bar widths (0–100). Works on decimal strings. */
export function percentOf(part: string, total: string): number {
  const t = Number(total);
  const p = Number(part);
  if (!Number.isFinite(t) || !Number.isFinite(p) || t <= 0 || p <= 0) return 0;
  return Math.min(100, Math.max(1, Math.round((p / t) * 100)));
}

/** Audit actions read as sentences: EXPENSE_CONFIRMED → "Expense confirmed". */
export function auditActionLabel(action: string): string {
  const words = action.toLowerCase().split('_').filter(Boolean);
  if (words.length === 0) return action;
  const text = words.join(' ');
  return text.charAt(0).toUpperCase() + text.slice(1);
}

export function fileSize(bytes: number | null | undefined): string {
  if (bytes == null || bytes < 0) return '';
  if (bytes < 1024) return `${bytes} B`;
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(0)} KB`;
  return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
}
