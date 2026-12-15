import { formatMoney, parseAmountInput } from '@/lib/money';

describe('formatMoney', () => {
  it.each([
    ['0', '₹0.00'],
    ['5', '₹5.00'],
    ['357.14', '₹357.14'],
    ['5000', '₹5,000.00'],
    ['28000', '₹28,000.00'],
    ['100000', '₹1,00,000.00'],
    ['1234567.5', '₹12,34,567.50'],
    ['-414.28', '-₹414.28'],
  ])('formats %s as %s (INR, Indian grouping)', (input, expected) => {
    expect(formatMoney(input)).toBe(expected);
  });

  it('uses western grouping for other currencies', () => {
    expect(formatMoney('1234567.5', 'USD')).toBe('$1,234,567.50');
  });

  it('supports signed balances and compact whole amounts', () => {
    expect(formatMoney('585.70', 'INR', { signed: true })).toBe('+₹585.70');
    expect(formatMoney('0', 'INR', { signed: true })).toBe('₹0.00');
    expect(formatMoney('2000.00', 'INR', { compactWhole: true })).toBe('₹2,000');
  });

  it('never loses precision on large amounts', () => {
    expect(formatMoney('9007199254740993.01')).toBe('₹9,00,71,99,25,47,40,993.01');
  });
});

describe('parseAmountInput', () => {
  it.each([
    ['5000', '5000.00'],
    ['₹ 1,500.5', '1500.50'],
    ['0.01', '0.01'],
  ])('accepts %s', (input, expected) => {
    expect(parseAmountInput(input)).toBe(expected);
  });

  it.each(['', 'abc', '0', '-5', '1.234', '1e3'])('rejects %p', (input) => {
    expect(parseAmountInput(input)).toBeNull();
  });
});
