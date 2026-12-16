import { createApiClient } from '@/api/client';
import { receiptsApi, toHex, uploadReceipt } from '@/api/receipts';
import { settlementApi, type Step } from '@/api/settlement';
import { describeStep, validPartialAmount } from '@/features/settlement/format';

jest.mock('@/lib/ids', () => ({ newIdempotencyKey: () => 'k' }));

const ref = (id: string, displayName: string) => ({ id, displayName, removed: false });

const plan = {
  id: 's2',
  planVersion: 2,
  basedOnLedgerSeq: 14,
  status: 'PUBLISHED',
  algorithm: 'GREEDY_FUND_FIRST_V1',
  currency: 'INR',
  custodian: ref('y', 'Yash'),
  fundBalance: '10200.00',
  fundRemaining: '0.00',
  totals: { receivable: '11028.56', payable: '828.56', fund: '10200.00' },
  steps: [
    {
      id: '1',
      kind: 'RETAIN',
      from: null,
      to: ref('y', 'Yash'),
      amount: '585.70',
      carriedOutBy: ref('y', 'Yash'),
      mine: true,
    },
  ],
  balances: [{ member: ref('y', 'Yash'), ledgerNet: '585.70', outstanding: '585.70' }],
  reserved: [],
  complete: false,
  seesEverything: true,
  createdAt: '2026-12-20T10:00:00Z',
  publishedAt: '2026-12-20T10:05:00Z',
};

function json(body: unknown, status = 200) {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
}

function client(fetchImpl: jest.Mock) {
  return createApiClient({ baseUrl: 'http://api.test', fetchImpl, getAccessToken: async () => 't' });
}

describe('settlement api', () => {
  it('reads the current plan and records a part payment with an idempotency key', async () => {
    const fetchImpl = jest.fn().mockResolvedValueOnce(json(plan));
    const api = settlementApi(client(fetchImpl));
    const p = await api.current('g1');
    expect(p.steps[0]?.amount).toBe('585.70');
    expect(fetchImpl.mock.calls[0]?.[0]).toBe('http://api.test/api/v1/groups/g1/settlements/current');

    fetchImpl.mockResolvedValueOnce(json({ title: 'x' }, 409));
    await expect(
      api.recordPayment('g1', { settlementId: 's1', stepId: '1', amount: '100' }, 'key-1'),
    ).rejects.toBeTruthy();
    const [url, init] = fetchImpl.mock.calls[1] as [string, RequestInit];
    expect(url).toBe('http://api.test/api/v1/groups/g1/payments');
    expect((init.headers as Record<string, string>)['Idempotency-Key']).toBe('key-1');
    expect(JSON.parse(init.body as string)).toEqual({ settlementId: 's1', stepId: '1', amount: '100' });
  });

  it('describes steps from the reader’s point of view', () => {
    const step = plan.steps[0] as Step;
    expect(describeStep(step, 'INR', 'y')).toBe('You keep ₹585.70 of the fund');
    expect(describeStep(step, 'INR', 'other')).toBe('Yash keeps ₹585.70 of the fund');
    const payout: Step = {
      ...step,
      kind: 'FUND_PAYOUT',
      to: ref('k', 'Kedar'),
      amount: '4585.70',
      mine: false,
    };
    expect(describeStep(payout, 'INR', 'k')).toBe('Yash pays You ₹4,585.70 from the fund');
    const transfer: Step = {
      ...step,
      kind: 'TRANSFER',
      from: ref('h', 'Harsh'),
      to: ref('m', 'Mayur'),
      amount: '414.28',
      carriedOutBy: ref('h', 'Harsh'),
    };
    expect(describeStep(transfer, 'INR', 'h')).toBe('You pay Mayur ₹414.28');
  });

  it('accepts part payments up to what is due, in paise', () => {
    expect(validPartialAmount('100', '414.28')).toBe('100');
    expect(validPartialAmount('414.28', '414.28')).toBe('414.28');
    expect(validPartialAmount('414.29', '414.28')).toBeNull();
    expect(validPartialAmount('0', '414.28')).toBeNull();
    expect(validPartialAmount('1.234', '414.28')).toBeNull();
    expect(validPartialAmount('1,000', '5000.00')).toBe('1000');
    expect(validPartialAmount('abc', '5000.00')).toBeNull();
  });
});

describe('receipt upload', () => {
  const receipt = (over: object = {}) => ({
    id: 'r1',
    mime: 'image/jpeg',
    sizeBytes: 3,
    sha256: 'ab'.repeat(32),
    status: 'PENDING_UPLOAD',
    uploadedBy: 'y',
    linked: [],
    createdAt: '2026-12-20T10:00:00Z',
    duplicateOf: null,
    url: null,
    ...over,
  });

  it('asks for a URL, PUTs the bytes to storage with the signed headers, completes and links', async () => {
    const fetchImpl = jest
      .fn()
      .mockResolvedValueOnce(
        json(
          receipt({
            url: {
              url: 'https://s3.test/bucket/key?sig=1',
              method: 'PUT',
              headers: { 'Content-Type': 'image/jpeg', 'Content-Length': '3' },
              expiresAt: '2026-12-20T10:05:00Z',
            },
          }),
          201,
        ),
      )
      .mockResolvedValueOnce(new Response(null, { status: 200 }))
      .mockResolvedValueOnce(json(receipt({ status: 'READY' })))
      .mockResolvedValueOnce(json(receipt({ status: 'READY', linked: [{ type: 'EXPENSE', id: 'e1' }] })));
    const api = receiptsApi(client(fetchImpl));
    const out = await uploadReceipt(
      api,
      'g1',
      'e1',
      { bytes: new Uint8Array([1, 2, 3]), mime: 'image/jpeg', sha256: 'ab'.repeat(32) },
      fetchImpl,
    );
    expect(out.linked).toEqual([{ type: 'EXPENSE', id: 'e1' }]);
    const urls = fetchImpl.mock.calls.map((c) => c[0]);
    expect(urls).toEqual([
      'http://api.test/api/v1/groups/g1/receipts/upload-url',
      'https://s3.test/bucket/key?sig=1',
      'http://api.test/api/v1/groups/g1/receipts/r1/complete',
      'http://api.test/api/v1/groups/g1/receipts/r1/links',
    ]);
    const put = fetchImpl.mock.calls[1]?.[1] as RequestInit;
    expect(put.method).toBe('PUT');
    // The upload goes straight to storage: no API token, and Content-Length is left to the platform.
    expect(put.headers).toEqual({ 'Content-Type': 'image/jpeg' });
  });

  it('formats a digest as lowercase hex', () => {
    expect(toHex(new Uint8Array([0, 15, 255]).buffer)).toBe('000fff');
  });
});
