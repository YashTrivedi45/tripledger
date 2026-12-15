import { createApiClient } from '@/api/client';
import { financeApi } from '@/api/finance';

const ref = (id: string, displayName: string) => ({ id, displayName, removed: false });

const expense = {
  id: 'e1',
  status: 'PROPOSED',
  amount: '900.00',
  currency: 'INR',
  category: 'FOOD',
  description: 'Dinner',
  expenseDate: '2026-12-20',
  splitType: 'EQUAL',
  splitValues: {},
  fundingSources: [{ type: 'MEMBER', member: ref('m2', 'Mayur'), amount: '900.00' }],
  splits: [
    { member: ref('m1', 'Yash'), amount: '300.00' },
    { member: ref('m2', 'Mayur'), amount: '300.00' },
    { member: ref('m3', 'Ankit'), amount: '300.00' },
  ],
  channel: 'MANUAL',
  proposedBy: ref('m3', 'Ankit'),
  confirmedBy: null,
  confirmedAt: null,
  closedBy: null,
  closedAt: null,
  closeReason: null,
  supersedesExpenseId: null,
  supersededByExpenseId: null,
  awaiting: [ref('m2', 'Mayur')],
  actions: ['REJECT', 'CORRECT'],
  createdAt: '2026-12-20T10:00:00Z',
  updatedAt: '2026-12-20T10:00:00Z',
  version: 1,
};

function setup(body: unknown) {
  const fetchImpl = jest
    .fn()
    .mockResolvedValue(
      new Response(JSON.stringify(body), { status: 201, headers: { 'Content-Type': 'application/json' } }),
    );
  const client = createApiClient({ baseUrl: 'http://api.test', fetchImpl, getAccessToken: async () => 't' });
  return { api: financeApi(client), fetchImpl };
}

describe('finance api', () => {
  it('creates an expense with an idempotency key and parses money as strings', async () => {
    const { api, fetchImpl } = setup(expense);
    const e = await api.createExpense(
      'g1',
      {
        clientRef: 'e-0000001',
        fundingSources: [{ type: 'MEMBER', memberId: 'm2' }],
        amount: '900.00',
        category: 'FOOD',
        description: 'Dinner',
        expenseDate: '2026-12-20',
        splitType: 'EQUAL',
      },
      'key-1',
    );
    expect(e.splits.map((s) => s.amount)).toEqual(['300.00', '300.00', '300.00']);
    const [url, init] = fetchImpl.mock.calls[0];
    expect(url).toBe('http://api.test/api/v1/groups/g1/expenses');
    expect(init.headers['Idempotency-Key']).toBe('key-1');
  });

  it('filters the register by status', async () => {
    const { api, fetchImpl } = setup([expense]);
    await api.expenses('g1', ['REJECTED', 'REVERSED']);
    expect(fetchImpl.mock.calls[0][0]).toBe(
      'http://api.test/api/v1/groups/g1/expenses?status=REJECTED,REVERSED',
    );
  });

  it('rejects a response with a numeric amount instead of a decimal string', async () => {
    const { api } = setup({ ...expense, amount: 900 });
    await expect(api.expense('g1', 'e1')).rejects.toThrow();
  });

  it('sends a reason only when given', async () => {
    const { api, fetchImpl } = setup({ ...expense, status: 'REJECTED' });
    await api.rejectExpense('g1', 'e1');
    expect(fetchImpl.mock.calls[0][1].body).toBe('{}');
  });
});
