import {
  emptyForm,
  type ExpenseForm,
  fromExpense,
  payerLabel,
  toInput,
  validate,
} from '@/features/finance/form';

const base = (patch: Partial<ExpenseForm> = {}): ExpenseForm =>
  emptyForm('e-ref-0001', '2026-12-20', {
    description: 'Villa advance',
    amount: '5000',
    payerId: 'kedar',
    participantIds: ['yash', 'kedar', 'ankit'],
    ...patch,
  });

describe('expense form', () => {
  it('builds an equal split paid by one person', () => {
    expect(toInput(base())).toEqual({
      clientRef: 'e-ref-0001',
      fundingSources: [{ type: 'MEMBER', memberId: 'kedar' }],
      amount: '5000.00',
      category: 'MISC',
      description: 'Villa advance',
      expenseDate: '2026-12-20',
      splitType: 'EQUAL',
      participantIds: ['yash', 'kedar', 'ankit'],
    });
  });

  it('pays from the fund, or splits between the fund and a person', () => {
    expect(toInput(base({ payerMode: 'FUND', payerId: null }))?.fundingSources).toEqual([{ type: 'FUND' }]);
    expect(toInput(base({ payerMode: 'FUND_AND_MEMBER', fundPart: '3000' }))?.fundingSources).toEqual([
      { type: 'FUND', amount: '3000.00' },
      { type: 'MEMBER', memberId: 'kedar', amount: '2000.00' },
    ]);
    expect(validate(base({ payerMode: 'FUND_AND_MEMBER', fundPart: '5000' })).fundPart).toBeDefined();
  });

  it('reports what is missing and never sends an invalid request', () => {
    const errors = validate(base({ description: ' ', amount: '10.005', payerId: null, participantIds: [] }));
    expect(Object.keys(errors).sort()).toEqual(['amount', 'description', 'payer', 'split']);
    expect(toInput(base({ amount: '-5' }))).toBeNull();
    expect(toInput(base({ expenseDate: '20/12/2026' }))).toBeNull();
  });

  it('checks exact amounts and percentages add up', () => {
    const exact = base({ splitType: 'EXACT', values: { yash: '2000', kedar: '2000', ankit: '500' } });
    expect(validate(exact).split).toBe('Amounts add up to 4500.00, not 5000.00');
    const fixed = { ...exact, values: { ...exact.values, ankit: '1000' } };
    expect(toInput(fixed)?.splitValues).toEqual({ yash: '2000', kedar: '2000', ankit: '1000' });

    expect(
      validate(base({ splitType: 'PERCENTAGE', values: { yash: '50', kedar: '30', ankit: '10' } })).split,
    ).toMatch(/not 100/);
    expect(validate(base({ splitType: 'SHARES', values: { yash: '2', kedar: '1' } })).split).toBe(
      'Fill in a number for everyone',
    );
  });

  it('pre-fills a correction from the saved expense', () => {
    const form = fromExpense('e-ref-0002', {
      description: 'Paragliding',
      amount: '1500.00',
      category: 'ACTIVITY',
      expenseDate: '2026-12-21',
      splitType: 'EQUAL',
      splitValues: {},
      fundingSources: [
        { type: 'FUND', member: null, amount: '1000.00' },
        { type: 'MEMBER', member: { id: 'yash' }, amount: '500.00' },
      ],
      splits: [{ member: { id: 'yash' } }, { member: { id: 'ankit' } }],
    });
    expect(form).toMatchObject({
      clientRef: 'e-ref-0002',
      payerMode: 'FUND_AND_MEMBER',
      payerId: 'yash',
      fundPart: '1000.00',
      participantIds: ['yash', 'ankit'],
    });
    expect(toInput(form)?.fundingSources).toEqual([
      { type: 'FUND', amount: '1000.00' },
      { type: 'MEMBER', memberId: 'yash', amount: '500.00' },
    ]);
  });

  it('names payers', () => {
    expect(
      payerLabel([
        { type: 'FUND', member: null },
        { type: 'MEMBER', member: { displayName: 'Yash' } },
      ]),
    ).toBe('the fund + Yash');
  });
});
