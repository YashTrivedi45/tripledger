import { createApiClient } from '@/api/client';
import { notificationsApi } from '@/api/notifications';
import { settlementApi } from '@/api/settlement';
import { isOpenPayment, normalizeUtr, normalizeVpa, PAYMENT_STATUS } from '@/features/settlement/format';
import { notificationHref } from '@/features/notifications/routes';

const ref = (id: string, displayName: string) => ({ id, displayName, removed: false });

const payment = {
  id: 'p1',
  settlementId: 's1',
  planVersion: 2,
  stepId: 'st1',
  kind: 'TRANSFER',
  from: ref('m2', 'Mayur'),
  to: ref('m3', 'Ankit'),
  carriedOutBy: ref('m2', 'Mayur'),
  amount: '300.00',
  currency: 'INR',
  method: 'UPI',
  note: null,
  status: 'INITIATED',
  upiTxnRef: 'TL65A1B2C3',
  utr: null,
  evidenceReceiptId: null,
  expiresAt: '2026-12-20T10:30:00Z',
  recordedBy: ref('m2', 'Mayur'),
  confirmedBy: null,
  confirmedAt: null,
  disputeReason: null,
  closedBy: null,
  closedAt: null,
  closeReason: null,
  journalId: null,
  history: [{ status: 'INITIATED', at: '2026-12-20T10:00:00Z', by: ref('m2', 'Mayur'), note: null }],
  createdAt: '2026-12-20T10:00:00Z',
  canClaim: true,
  canConfirm: false,
  canDispute: false,
  canCancel: true,
  canPayWithUpi: true,
};

function client(body: unknown, status = 200) {
  const fetchImpl = jest
    .fn()
    .mockImplementation(async () =>
      status === 204
        ? new Response(null, { status })
        : new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }),
    );
  return {
    c: createApiClient({ baseUrl: 'http://api.test', fetchImpl, getAccessToken: async () => 't' }),
    fetchImpl,
  };
}

describe('UPI settlement payments', () => {
  it('starts a UPI payment once per idempotency key', async () => {
    const { c, fetchImpl } = client(payment, 201);
    const p = await settlementApi(c).startUpi(
      'g1',
      { settlementId: 's1', stepId: 'st1', amount: '300' },
      'k-1',
    );
    expect(p.status).toBe('INITIATED');
    expect(p.canPayWithUpi).toBe(true);
    const [url, init] = fetchImpl.mock.calls[0];
    expect(url).toBe('http://api.test/api/v1/groups/g1/payments/upi');
    expect(new Headers(init.headers).get('Idempotency-Key')).toBe('k-1');
  });

  it('rejects a link that is not a UPI pay link', async () => {
    const bad = {
      uri: 'https://evil.test',
      qrPngBase64: '',
      payeeName: 'A',
      payeeVpa: 'a@b',
      amount: '1.00',
      txnRef: 'x',
      expiresAt: 'x',
    };
    const { c } = client(bad);
    await expect(settlementApi(c).upiLink('g1', 'p1')).rejects.toBeTruthy();
  });

  it('claims with a UTR and filters the payment history', async () => {
    const { c, fetchImpl } = client({ ...payment, status: 'CLAIMED', utr: '412356789012' });
    await settlementApi(c).claimPayment('g1', 'p1', { utr: '412356789012' });
    expect(JSON.parse(fetchImpl.mock.calls[0][1].body)).toEqual({ utr: '412356789012' });

    const list = client([payment]);
    await settlementApi(list.c).payments('g1', { status: ['CLAIMED', 'DISPUTED'], memberId: 'm2' });
    expect(list.fetchImpl.mock.calls[0][0]).toBe(
      'http://api.test/api/v1/groups/g1/payments?status=CLAIMED%2CDISPUTED&memberId=m2',
    );
  });

  it('validates bank references and UPI IDs like the server', () => {
    expect(normalizeUtr('4123 5678 9012')).toBe('412356789012');
    expect(normalizeUtr('')).toBe('');
    expect(normalizeUtr('12345')).toBeNull();
    expect(normalizeVpa(' Kedar@OkAxis ')).toBe('kedar@okaxis');
    expect(normalizeVpa('not a upi id')).toBeNull();
    expect(normalizeVpa('')).toBe('');
  });

  it('knows which payments still hold part of the plan', () => {
    expect(
      ['INITIATED', 'CLAIMED', 'DISPUTED'].every((status) => isOpenPayment({ status: status as never })),
    ).toBe(true);
    expect(isOpenPayment({ status: 'EXPIRED' })).toBe(false);
    expect(Object.keys(PAYMENT_STATUS)).toHaveLength(6);
  });
});

describe('notifications', () => {
  it('routes taps to the right screen and ignores anything odd', () => {
    expect(notificationHref({ groupId: 'g1', screen: 'settle', id: 'p1' })).toBe('/groups/g1/settle');
    expect(notificationHref({ groupId: 'g1', screen: 'expense', id: 'e1' })).toBe('/groups/g1/expenses/e1');
    expect(notificationHref({ groupId: 'g1', screen: 'fund' })).toBe('/groups/g1/fund');
    expect(notificationHref({ groupId: 'g1', screen: 'unknown' })).toBe('/groups/g1');
    expect(notificationHref({ groupId: '../../evil', screen: 'settle' })).toBeNull();
    expect(notificationHref({ groupId: 'g1', screen: 'expense', id: 'x/y' })).toBe('/groups/g1/expenses');
    expect(notificationHref(undefined)).toBeNull();
  });

  it('reads the feed and registers this phone', async () => {
    const feed = {
      items: [
        {
          id: 'n1',
          groupId: 'g1',
          type: 'CONFIRMATION_REQUEST',
          title: 'Goa · Did you receive a payment?',
          body: 'Mayur says they paid Ankit ₹300.00',
          data: { groupId: 'g1', screen: 'settle', id: 'p1' },
          read: false,
          createdAt: '2026-12-20T10:00:00Z',
        },
      ],
      unread: 1,
      nextBefore: null,
    };
    const { c, fetchImpl } = client(feed);
    const f = await notificationsApi(c).feed(undefined, 30);
    expect(f.items[0]?.data.screen).toBe('settle');
    expect(fetchImpl.mock.calls[0][0]).toBe('http://api.test/api/v1/notifications?limit=30');

    const dev = client(null, 204);
    await notificationsApi(dev.c).registerDevice('install1', 'ExponentPushToken[abc]', 'android');
    expect(dev.fetchImpl.mock.calls[0][1].method).toBe('PUT');
    expect(dev.fetchImpl.mock.calls[0][0]).toBe('http://api.test/api/v1/me/devices/install1');
  });
});
