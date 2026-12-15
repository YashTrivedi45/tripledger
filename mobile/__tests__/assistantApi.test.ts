import { assistantApi, cardsByMessage, type Extraction, isAmount } from '@/api/assistant';
import { createApiClient } from '@/api/client';

const extraction: Extraction = {
  id: 'x1',
  messageId: 'msg1',
  cardMessageId: 'card1',
  index: 0,
  status: 'PROPOSED',
  speaker: { id: 'm1', displayName: 'Yash' },
  question: null,
  proposal: {
    kind: 'EXPENSE' as const,
    amount: '1200.00',
    currency: 'INR',
    description: 'Dinner',
    category: 'FOOD',
    expenseDate: '2026-12-15',
    splitType: 'EQUAL',
    payers: [{ memberId: 'm1', displayName: 'Yash', amount: '1200.00' }],
    participants: [],
    splitValues: {},
    contributor: null,
    method: null,
    reference: null,
  },
  checkNeeded: false,
  reasonCode: null,
  note: null,
  result: null,
  actions: { answer: false, confirm: true, reject: true },
  createdAt: '2026-12-15T10:00:00Z',
  updatedAt: '2026-12-15T10:00:00Z',
};

function setup(body: unknown) {
  const fetchImpl = jest
    .fn()
    .mockResolvedValue(
      new Response(JSON.stringify(body), { status: 200, headers: { 'Content-Type': 'application/json' } }),
    );
  const client = createApiClient({ baseUrl: 'http://api.test', fetchImpl, getAccessToken: async () => 't' });
  return { api: assistantApi(client), fetchImpl };
}

describe('assistant api', () => {
  it('parses proposals with money as strings', async () => {
    const { api } = setup([extraction]);
    const [x] = await api.list('g1');
    expect(x?.proposal?.amount).toBe('1200.00');
    expect(x?.actions.confirm).toBe(true);
  });

  it('sends only the edits that were made when confirming', async () => {
    const { api, fetchImpl } = setup({ ...extraction, status: 'ACCEPTED' });
    await api.confirm('g1', 'x1', { amount: '1300' });
    const [url, init] = fetchImpl.mock.calls[0] as [string, RequestInit];
    expect(url).toBe('http://api.test/api/v1/groups/g1/extractions/x1/confirm');
    expect(init.method).toBe('POST');
    expect(JSON.parse(init.body as string)).toEqual({ amount: '1300' });
  });

  it('answers with the option value', async () => {
    const { api, fetchImpl } = setup(extraction);
    await api.answer('g1', 'x1', 'ALL');
    const [, init] = fetchImpl.mock.calls[0] as [string, RequestInit];
    expect(JSON.parse(init.body as string)).toEqual({ value: 'ALL' });
  });

  it('accepts an unknown status from a newer server', async () => {
    const { api } = setup([{ ...extraction, status: 'SOMETHING_NEW' }]);
    await expect(api.list('g1')).resolves.toHaveLength(1);
  });

  it('maps each card message to its extraction', () => {
    const cards = cardsByMessage([
      extraction as Extraction,
      { ...extraction, id: 'x2', cardMessageId: null },
    ]);
    expect(cards.get('card1')?.id).toBe('x1');
    expect(cards.size).toBe(1);
  });

  it('validates typed amounts', () => {
    expect(isAmount('150')).toBe(true);
    expect(isAmount('150.5')).toBe(true);
    expect(isAmount('0')).toBe(false);
    expect(isAmount('1.234')).toBe(false);
    expect(isAmount('abc')).toBe(false);
  });
});
