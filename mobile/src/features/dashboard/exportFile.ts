import type { ExportDownload } from '@/api/dashboard';

export const XLSX_MIME = 'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet';

/** What saving needs from the phone; injected so it can be tested without a device. */
export interface FileDeps {
  /** Downloads to the app's cache under this name, replacing an older copy; returns the local URI. */
  download(url: string, fileName: string): Promise<string>;
  canShare(): Promise<boolean>;
  share(uri: string, mime: string, title: string): Promise<void>;
}

export type SaveResult = { kind: 'shared'; uri: string } | { kind: 'saved'; uri: string };

/**
 * Fetches a fresh short-lived link, downloads the workbook and opens the share sheet, from which the user saves
 * it to Files / Drive or sends it on. Where sharing is not available the file stays in the app's cache.
 */
export async function saveWorkbook(link: () => Promise<ExportDownload>, deps: FileDeps): Promise<SaveResult> {
  const { url, fileName } = await link();
  const uri = await deps.download(url, safeFileName(fileName));
  if (!(await deps.canShare())) return { kind: 'saved', uri };
  await deps.share(uri, XLSX_MIME, fileName);
  return { kind: 'shared', uri };
}

/** The server already sends a safe name; this guards the path on the phone regardless. */
export function safeFileName(name: string): string {
  const base = name.replace(/[^A-Za-z0-9._-]/g, '_').replace(/^\.+/, '');
  const trimmed = base.length > 80 ? base.slice(0, 80) : base;
  const withExt = trimmed.toLowerCase().endsWith('.xlsx') ? trimmed : `${trimmed || 'trip'}.xlsx`;
  return withExt === '.xlsx' ? 'trip.xlsx' : withExt;
}

/** Plain words for the failure codes the server records. */
export function exportFailureText(code: string | null | undefined): string {
  switch (code) {
    case 'ledger-does-not-reconcile':
      return 'The ledger did not reconcile, so no file was made. Check the admin overview and try again.';
    case 'reconciliation-mismatch':
      return "The workbook's totals did not match the ledger, so it was not published. Please try again.";
    case 'ledger-busy':
      return 'New entries kept arriving while the file was being made. Try again in a moment.';
    case 'requester-not-admin':
      return 'Only group admins can export.';
    default:
      return 'The export did not finish. Please try again.';
  }
}
