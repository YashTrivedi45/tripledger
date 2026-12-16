import { z } from 'zod';

import type { ApiClient } from './client';

const money = z.string().regex(/^-?\d+(\.\d{1,2})?$/);
const gid = (groupId: string) => `/groups/${encodeURIComponent(groupId)}`;

// ---- home ---------------------------------------------------------------------------------------------------------

export const HomeDashboardSchema = z.object({
  groups: z.array(
    z.object({
      groupId: z.string(),
      name: z.string(),
      currency: z.string(),
      status: z.string(),
      role: z.string(),
      /** Positive: the group owes me; negative: I owe. */
      net: money,
      /** Expenses and contributions waiting for my confirmation. */
      toConfirm: z.number(),
      /** Payments I should confirm I received. */
      paymentsToConfirm: z.number(),
    }),
  ),
  /** Per currency: never added across currencies. */
  totals: z.array(z.object({ currency: z.string(), toReceive: money, toPay: money })),
  pendingActions: z.number(),
  unread: z.number(),
});
export type HomeDashboard = z.infer<typeof HomeDashboardSchema>;

// ---- a group ------------------------------------------------------------------------------------------------------

export const ReconciliationFiguresSchema = z.object({
  ok: z.boolean(),
  ledgerSeq: z.number(),
  totalExpenses: money,
  paidPersonally: money,
  totalShares: money,
  fundCollected: money,
  fundSpent: money,
  fundBalance: money,
  totalReceivable: money,
  totalPayable: money,
});

export const EXPORT_STATUSES = ['PENDING', 'RUNNING', 'READY', 'FAILED', 'EXPIRED'] as const;
export const ExportStatusSchema = z.enum(EXPORT_STATUSES);
export type ExportStatus = z.infer<typeof ExportStatusSchema>;

export const GroupDashboardSchema = z.object({
  group: z.object({
    id: z.string(),
    name: z.string(),
    currency: z.string(),
    status: z.string(),
    startDate: z.string().nullable(),
    endDate: z.string().nullable(),
    memberCount: z.number(),
    ledgerSeq: z.number(),
  }),
  me: z.object({
    memberId: z.string(),
    role: z.string(),
    custodian: z.boolean(),
    paidPersonally: money,
    contributed: money,
    share: money,
    settled: money,
    net: money,
  }),
  spending: z.object({
    total: money,
    count: z.number(),
    myShare: money,
    paidFromFund: money,
    byCategory: z.array(z.object({ category: z.string(), amount: money, count: z.number() })),
  }),
  fund: z.object({
    enabled: z.boolean(),
    balance: money,
    collected: money,
    spent: money,
    expected: money,
    myContributed: money,
    myRemaining: money,
  }),
  actions: z.object({
    expensesToConfirm: z.number(),
    contributionsToConfirm: z.number(),
    paymentsToConfirm: z.number(),
    paymentsToMake: z.number(),
    toPay: money,
    toReceive: money,
  }),
  settlement: z.object({ status: z.string(), planVersion: z.number(), complete: z.boolean() }),
  /** Only for group admins. */
  admin: z
    .object({
      reconciliation: ReconciliationFiguresSchema,
      proposedExpenses: z.number(),
      proposedContributions: z.number(),
      paymentsInProgress: z.number(),
      paymentsDisputed: z.number(),
      lastExport: z
        .object({
          id: z.string(),
          status: ExportStatusSchema,
          createdAt: z.string(),
          failure: z.string().nullable(),
        })
        .nullable(),
    })
    .nullable(),
});
export type GroupDashboard = z.infer<typeof GroupDashboardSchema>;

// ---- exports ------------------------------------------------------------------------------------------------------

export const ExportJobSchema = z.object({
  id: z.string(),
  status: ExportStatusSchema,
  ledgerSeq: z.number(),
  fileName: z.string().nullable(),
  sizeBytes: z.number().nullable(),
  sha256: z.string().nullable(),
  /** Why it failed, as a code: ledger-does-not-reconcile, reconciliation-mismatch, ledger-busy, ... */
  failure: z.string().nullable(),
  createdAt: z.string(),
  finishedAt: z.string().nullable(),
  expiresAt: z.string().nullable(),
});
export type ExportJob = z.infer<typeof ExportJobSchema>;

export const DownloadSchema = z.object({ url: z.string(), fileName: z.string(), expiresAt: z.string() });
export type ExportDownload = z.infer<typeof DownloadSchema>;

// ---- audit log ----------------------------------------------------------------------------------------------------

export const AuditEntrySchema = z.object({
  id: z.string(),
  actorMemberId: z.string().nullable(),
  /** Display name of the member who acted; null for the system. */
  actor: z.string().nullable(),
  actorType: z.string().nullable(),
  action: z.string(),
  entityType: z.string().nullable(),
  entityId: z.string().nullable(),
  details: z.record(z.string(), z.unknown()).nullable(),
  at: z.string(),
});
export type AuditEntry = z.infer<typeof AuditEntrySchema>;

export const AuditPageSchema = z.object({
  items: z.array(AuditEntrySchema),
  nextBefore: z.string().nullable(),
});
export type AuditPage = z.infer<typeof AuditPageSchema>;

export function dashboardApi(client: ApiClient) {
  return {
    home: () => client.request('/dashboard', { schema: HomeDashboardSchema }),
    group: (groupId: string) => client.request(`${gid(groupId)}/dashboard`, { schema: GroupDashboardSchema }),

    /** Admin: start building the workbook. Returns the job already running, if there is one. */
    startExport: (groupId: string) =>
      client.request(`${gid(groupId)}/exports`, { method: 'POST', body: {}, schema: ExportJobSchema }),
    exports: (groupId: string) =>
      client.request(`${gid(groupId)}/exports`, { schema: z.array(ExportJobSchema) }),
    exportJob: (groupId: string, id: string) =>
      client.request(`${gid(groupId)}/exports/${encodeURIComponent(id)}`, { schema: ExportJobSchema }),
    /** A link valid for a few minutes. Ask for a new one each time. */
    downloadLink: (groupId: string, id: string) =>
      client.request(`${gid(groupId)}/exports/${encodeURIComponent(id)}/download`, {
        schema: DownloadSchema,
      }),

    auditLog: (groupId: string, before?: string, limit = 50) => {
      const q = new URLSearchParams({ limit: String(limit) });
      if (before) q.set('before', before);
      return client.request(`${gid(groupId)}/audit-logs?${q.toString()}`, { schema: AuditPageSchema });
    },
  };
}
