import { shouldPersistQuery } from '@/providers/AppProviders';

const q = (queryKey: unknown[], status: 'success' | 'error' | 'pending' = 'success') =>
  ({ queryKey, state: { status } }) as unknown as Parameters<typeof shouldPersistQuery>[0];

describe('offline cache', () => {
  it('keeps groups, money and chat lists for offline use', () => {
    expect(shouldPersistQuery(q(['groups']))).toBe(true);
    expect(shouldPersistQuery(q(['finance', 'g1', 'balances']))).toBe(true);
    expect(shouldPersistQuery(q(['finance', 'g1', 'expenses', 'all']))).toBe(true);
    expect(shouldPersistQuery(q(['dashboard', 'home']))).toBe(true);
  });

  it('does not keep short-lived links, invite codes, previews or failed queries', () => {
    expect(shouldPersistQuery(q(['finance', 'g1', 'upi-link', 'p1']))).toBe(false);
    expect(shouldPersistQuery(q(['receipts', 'g1', 'view', 'r1']))).toBe(false);
    expect(shouldPersistQuery(q(['finance', 'g1', 'exports', 'x']))).toBe(false);
    expect(shouldPersistQuery(q(['groups', 'g1', 'invitations']))).toBe(false);
    expect(shouldPersistQuery(q(['finance', 'g1', 'preview', '{}']))).toBe(false);
    expect(shouldPersistQuery(q(['finance', 'g1', 'audit-log']))).toBe(false);
    expect(shouldPersistQuery(q(['groups'], 'error'))).toBe(false);
  });
});
