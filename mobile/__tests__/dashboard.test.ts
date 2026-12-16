import { createApiClient } from '@/api/client';
import { dashboardApi, type ExportJob } from '@/api/dashboard';
import {
  exportFailureText,
  type FileDeps,
  safeFileName,
  saveWorkbook,
  XLSX_MIME,
} from '@/features/dashboard/exportFile';
import { auditActionLabel, categoryLabel, fileSize, percentOf } from '@/features/dashboard/format';
import { isWorking } from '@/features/dashboard/queries';
import { notificationHref } from '@/features/notifications/routes';

jest.mock('@/api', () => ({ api: {} }));

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

function client(fetchImpl: jest.Mock) {
  return createApiClient({ baseUrl: 'http://api.test', fetchImpl, getAccessToken: async () => 't' });
}

const job = (over: Partial<ExportJob> = {}): ExportJob => ({
  id: 'j1',
  status: 'READY',
  ledgerSeq: 14,
  fileName: 'TripLedger-Udaipur-2026-12-20.xlsx',
  sizeBytes: 48_213,
  sha256: 'a'.repeat(64),
  failure: null,
  createdAt: '2026-12-20T10:00:00Z',
  finishedAt: '2026-12-20T10:00:03Z',
  expiresAt: '2026-12-27T10:00:03Z',
  ...over,
});

const groupDashboard = {
  group: {
    id: 'g1',
    name: 'Udaipur',
    currency: 'INR',
    status: 'ACTIVE',
    startDate: '2026-12-18',
    endDate: null,
    memberCount: 4,
    ledgerSeq: 14,
  },
  me: {
    memberId: 'm1',
    role: 'ADMIN',
    custodian: true,
    paidPersonally: '900.00',
    contributed: '1000.00',
    share: '1450.00',
    settled: '0.00',
    net: '450.00',
  },
  spending: {
    total: '5800.00',
    count: 5,
    myShare: '1450.00',
    paidFromFund: '3000.00',
    byCategory: [{ category: 'FOOD', amount: '3200.00', count: 3 }],
  },
  fund: {
    enabled: true,
    balance: '1000.00',
    collected: '4000.00',
    spent: '3000.00',
    expected: '4000.00',
    myContributed: '1000.00',
    myRemaining: '0.00',
  },
  actions: {
    expensesToConfirm: 1,
    contributionsToConfirm: 0,
    paymentsToConfirm: 0,
    paymentsToMake: 0,
    toPay: '0.00',
    toReceive: '450.00',
  },
  settlement: { status: 'PROVISIONAL', planVersion: 1, complete: false },
  admin: {
    reconciliation: {
      ok: true,
      ledgerSeq: 14,
      totalExpenses: '5800.00',
      paidPersonally: '2800.00',
      totalShares: '5800.00',
      fundCollected: '4000.00',
      fundSpent: '3000.00',
      fundBalance: '1000.00',
      totalReceivable: '1450.00',
      totalPayable: '450.00',
    },
    proposedExpenses: 1,
    proposedContributions: 0,
    paymentsInProgress: 0,
    paymentsDisputed: 0,
    lastExport: { id: 'j1', status: 'READY', createdAt: '2026-12-20T10:00:00Z', failure: null },
  },
};

describe('dashboard api', () => {
  it('reads the home and group dashboards', async () => {
    const fetchImpl = jest
      .fn()
      .mockResolvedValueOnce(
        json({
          groups: [
            {
              groupId: 'g1',
              name: 'Udaipur',
              currency: 'INR',
              status: 'ACTIVE',
              role: 'ADMIN',
              net: '-300.00',
              toConfirm: 1,
              paymentsToConfirm: 0,
            },
          ],
          totals: [{ currency: 'INR', toReceive: '0.00', toPay: '300.00' }],
          pendingActions: 1,
          unread: 2,
        }),
      )
      .mockResolvedValueOnce(json(groupDashboard))
      .mockResolvedValueOnce(json({ ...groupDashboard, admin: null }));
    const api = dashboardApi(client(fetchImpl));

    const home = await api.home();
    expect(home.totals[0]?.toPay).toBe('300.00');
    expect(fetchImpl.mock.calls[0]?.[0]).toBe('http://api.test/api/v1/dashboard');

    const g = await api.group('g1');
    expect(g.admin?.reconciliation.ok).toBe(true);
    expect(fetchImpl.mock.calls[1]?.[0]).toBe('http://api.test/api/v1/groups/g1/dashboard');
    // Members get no admin block.
    expect((await api.group('g1')).admin).toBeNull();
  });

  it('starts an export, polls it, and asks for a download link', async () => {
    const fetchImpl = jest
      .fn()
      .mockResolvedValueOnce(
        json(job({ status: 'PENDING', fileName: null, sizeBytes: null, sha256: null }), 202),
      )
      .mockResolvedValueOnce(json(job()))
      .mockResolvedValueOnce(
        json({ url: 'https://s3.test/x.xlsx?sig=1', fileName: 'TripLedger-Udaipur.xlsx', expiresAt: 'z' }),
      );
    const api = dashboardApi(client(fetchImpl));

    const started = await api.startExport('g1');
    expect(started.status).toBe('PENDING');
    expect(isWorking(started)).toBe(true);
    const [url, init] = fetchImpl.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('http://api.test/api/v1/groups/g1/exports');
    expect(init.method).toBe('POST');

    const done = await api.exportJob('g1', 'j1');
    expect(isWorking(done)).toBe(false);
    expect(fetchImpl.mock.calls[1]?.[0]).toBe('http://api.test/api/v1/groups/g1/exports/j1');

    const link = await api.downloadLink('g1', 'j1');
    expect(link.url).toContain('sig=1');
    expect(fetchImpl.mock.calls[2]?.[0]).toBe('http://api.test/api/v1/groups/g1/exports/j1/download');
  });

  it('pages the audit log with the cursor the server gives', async () => {
    const fetchImpl = jest.fn().mockResolvedValueOnce(
      json({
        items: [
          {
            id: 'a1',
            actorMemberId: 'm1',
            actor: 'Yash',
            actorType: 'USER',
            action: 'EXPENSE_CONFIRMED',
            entityType: 'EXPENSE',
            entityId: 'e1',
            details: { amount: '900.00' },
            at: '2026-12-20T10:00:00Z',
          },
        ],
        nextBefore: 'a1',
      }),
    );
    const page = await dashboardApi(client(fetchImpl)).auditLog('g1', 'a9', 20);
    expect(page.nextBefore).toBe('a1');
    expect(fetchImpl.mock.calls[0]?.[0]).toBe(
      'http://api.test/api/v1/groups/g1/audit-logs?limit=20&before=a9',
    );
  });
});

describe('saving the workbook', () => {
  const deps = (canShare: boolean): FileDeps & { calls: string[] } => {
    const calls: string[] = [];
    return {
      calls,
      download: jest.fn(async (url: string, name: string) => {
        calls.push(`download ${url} ${name}`);
        return `file:///cache/exports/${name}`;
      }),
      canShare: jest.fn(async () => canShare),
      share: jest.fn(async (uri: string, mime: string) => {
        calls.push(`share ${uri} ${mime}`);
      }),
    };
  };
  const link = async () => ({
    url: 'https://s3.test/f?sig=1',
    fileName: 'TripLedger-Udaipur-2026-12-20.xlsx',
    expiresAt: 'z',
  });

  it('downloads a fresh link and opens the share sheet', async () => {
    const d = deps(true);
    const r = await saveWorkbook(link, d);
    expect(r).toEqual({ kind: 'shared', uri: 'file:///cache/exports/TripLedger-Udaipur-2026-12-20.xlsx' });
    expect(d.calls).toEqual([
      'download https://s3.test/f?sig=1 TripLedger-Udaipur-2026-12-20.xlsx',
      `share file:///cache/exports/TripLedger-Udaipur-2026-12-20.xlsx ${XLSX_MIME}`,
    ]);
  });

  it('keeps the file when the phone cannot share', async () => {
    const d = deps(false);
    expect((await saveWorkbook(link, d)).kind).toBe('saved');
    expect(d.share).not.toHaveBeenCalled();
  });

  it('does not download when the link cannot be had', async () => {
    const d = deps(true);
    await expect(saveWorkbook(() => Promise.reject(new Error('409')), d)).rejects.toThrow('409');
    expect(d.download).not.toHaveBeenCalled();
  });

  it('never lets a file name leave the cache folder', () => {
    expect(safeFileName('../../etc/passwd')).toBe('_.._etc_passwd.xlsx');
    expect(safeFileName('TripLedger-Goa-2026-12-20.xlsx')).toBe('TripLedger-Goa-2026-12-20.xlsx');
    expect(safeFileName('')).toBe('trip.xlsx');
    expect(safeFileName('...')).toBe('trip.xlsx');
    expect(safeFileName('a'.repeat(200)).length).toBeLessThanOrEqual(85);
  });

  it('explains failures in plain words', () => {
    expect(exportFailureText('ledger-does-not-reconcile')).toMatch(/did not reconcile/);
    expect(exportFailureText('reconciliation-mismatch')).toMatch(/did not match the ledger/);
    expect(exportFailureText(null)).toMatch(/try again/);
  });
});

describe('dashboard formatting', () => {
  it('labels categories, bars, sizes and audit actions', () => {
    expect(categoryLabel('ACCOMMODATION')).toBe('Stay');
    expect(categoryLabel('NEW_THING')).toBe('New_thing');
    expect(percentOf('3200.00', '5800.00')).toBe(55);
    expect(percentOf('0.01', '5800.00')).toBe(1); // tiny but visible
    expect(percentOf('1', '0.00')).toBe(0);
    expect(fileSize(48_213)).toBe('47 KB');
    expect(fileSize(null)).toBe('');
    expect(auditActionLabel('EXPORT_DOWNLOADED')).toBe('Export downloaded');
  });

  it('opens the export screen from the "ready" notification', () => {
    expect(notificationHref({ groupId: 'g1', screen: 'export', id: 'j1' })).toBe('/groups/g1/export');
    expect(notificationHref({ groupId: 'g1', screen: 'dashboard' })).toBe('/groups/g1/dashboard');
  });
});
