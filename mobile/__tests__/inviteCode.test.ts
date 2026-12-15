import { parseNames } from '@/features/groups/names';
import { formatDateRange, parseIsoDate } from '@/lib/dates';
import { displayInviteCode, normalizeInviteCode } from '@/lib/inviteCode';

describe('invite codes', () => {
  it.each([
    ['ABCDE12345', 'ABCDE12345'],
    [' abcde-12345 ', 'ABCDE12345'],
    ['ABCDO1234I', 'ABCD01234I'.replace('I', '1')],
    ['tripledger://join/ABCDE12345', 'ABCDE12345'],
    ['https://tripledger.app/join/abcde-12345?x=1', 'ABCDE12345'],
  ])('normalizes %s', (input, expected) => {
    expect(normalizeInviteCode(input)).toBe(expected);
  });

  it.each(['', 'ABC', 'ABCDE123456', 'ABCDE1234U'])('rejects %s', (input) => {
    expect(normalizeInviteCode(input)).toBeNull();
  });

  it('displays in two halves', () => {
    expect(displayInviteCode('ABCDE12345')).toBe('ABCDE-12345');
  });
});

describe('dates', () => {
  it('validates calendar dates', () => {
    expect(parseIsoDate('')).toBeNull();
    expect(parseIsoDate('2026-12-20')).toBe('2026-12-20');
    expect(parseIsoDate('2026-02-30')).toBe(false);
    expect(parseIsoDate('20-12-2026')).toBe(false);
  });

  it('formats ranges', () => {
    expect(formatDateRange('2026-12-20', '2026-12-24')).toBe('20 Dec 2026 – 24 Dec 2026');
    expect(formatDateRange(null, null)).toBeNull();
  });
});

describe('placeholder names', () => {
  it('splits by line or comma and drops duplicates', () => {
    expect(parseNames('Ankit\n kedar \nKedar, Ravi  bhai\n\n')).toEqual(['Ankit', 'kedar', 'Ravi bhai']);
  });
});
