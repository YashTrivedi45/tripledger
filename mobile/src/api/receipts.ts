import { z } from 'zod';

import type { ApiClient } from './client';

const UrlSchema = z.object({
  url: z.string(),
  method: z.string(),
  headers: z.record(z.string(), z.string()),
  expiresAt: z.string(),
});

export const ReceiptSchema = z.object({
  id: z.string(),
  mime: z.string(),
  sizeBytes: z.number(),
  sha256: z.string(),
  status: z.enum(['PENDING_UPLOAD', 'READY', 'REJECTED']),
  uploadedBy: z.string(),
  linked: z.array(z.object({ type: z.string(), id: z.string() })),
  createdAt: z.string(),
  duplicateOf: z.string().nullable(),
  url: UrlSchema.nullable(),
});
export type Receipt = z.infer<typeof ReceiptSchema>;

export function receiptsApi(client: ApiClient) {
  const r = (groupId: string) => `/groups/${encodeURIComponent(groupId)}/receipts`;
  return {
    uploadUrl: (groupId: string, input: { mime: string; sizeBytes: number; sha256: string }) =>
      client.request(`${r(groupId)}/upload-url`, { method: 'POST', body: input, schema: ReceiptSchema }),
    complete: (groupId: string, id: string) =>
      client.request(`${r(groupId)}/${encodeURIComponent(id)}/complete`, {
        method: 'POST',
        body: {},
        schema: ReceiptSchema,
      }),
    /** Includes a link to view the file that expires in a few minutes. */
    view: (groupId: string, id: string) =>
      client.request(`${r(groupId)}/${encodeURIComponent(id)}`, { schema: ReceiptSchema }),
    link: (groupId: string, id: string, expenseId: string) =>
      client.request(`${r(groupId)}/${encodeURIComponent(id)}/links`, {
        method: 'POST',
        body: { expenseId },
        schema: ReceiptSchema,
      }),
    forExpense: (groupId: string, expenseId: string) =>
      client.request(`${r(groupId)}?expenseId=${encodeURIComponent(expenseId)}`, {
        schema: z.array(ReceiptSchema),
      }),
  };
}

export type ReceiptsApi = ReturnType<typeof receiptsApi>;

export class ReceiptUploadError extends Error {}

/**
 * Uploads prepared bytes straight to storage and attaches the receipt to an expense: ask for an upload URL, PUT the
 * bytes with the signed headers, let the server verify them, then link. The bytes never pass through the API server.
 */
export async function uploadReceipt(
  receipts: ReceiptsApi,
  groupId: string,
  expenseId: string,
  file: { bytes: Uint8Array; mime: string; sha256: string },
  fetchImpl: typeof fetch = fetch,
): Promise<Receipt> {
  const ticket = await receipts.uploadUrl(groupId, {
    mime: file.mime,
    sizeBytes: file.bytes.byteLength,
    sha256: file.sha256,
  });
  if (!ticket.url) {
    throw new ReceiptUploadError('The server did not return an upload link');
  }
  const headers: Record<string, string> = {};
  for (const [k, v] of Object.entries(ticket.url.headers)) {
    if (k.toLowerCase() !== 'content-length') headers[k] = v;
  }
  const res = await fetchImpl(ticket.url.url, {
    method: 'PUT',
    headers,
    body: file.bytes as unknown as BodyInit,
  });
  if (!res.ok) {
    throw new ReceiptUploadError(`Upload failed (${res.status})`);
  }
  await receipts.complete(groupId, ticket.id);
  return receipts.link(groupId, ticket.id, expenseId);
}

export function toHex(buf: ArrayBuffer): string {
  return Array.from(new Uint8Array(buf), (b) => b.toString(16).padStart(2, '0')).join('');
}
