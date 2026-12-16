import { z } from 'zod';

import { createApiClient } from '@/api/client';
import { createSessionManager, useSession } from '@/auth/session';
import type { TokenStorage } from '@/auth/tokenStorage';

const user = {
  id: 'u1',
  email: 'yash@example.test',
  phone: null,
  displayName: 'Yash',
  upiVpa: null,
  createdAt: '2026-12-01T00:00:00Z',
};

function session(n: number) {
  return { accessToken: `at-${n}`, tokenType: 'Bearer', expiresIn: 900, refreshToken: `rt-${n}`, user };
}

function json(status: number, body?: unknown) {
  return new Response(body === undefined ? '' : JSON.stringify(body), { status });
}

function memoryStorage(initial: string | null = null): TokenStorage & { value: string | null } {
  const s = {
    value: initial,
    getRefreshToken: async () => s.value,
    setRefreshToken: async (t: string) => {
      s.value = t;
    },
    clear: async () => {
      s.value = null;
    },
  };
  return s;
}

function setup(fetchImpl: jest.Mock, storage = memoryStorage('rt-0')) {
  // Same late binding as src/api/index.ts.
  let manager: ReturnType<typeof createSessionManager>;
  const client = createApiClient({
    baseUrl: 'http://api.test',
    fetchImpl,
    getAccessToken: () => manager.getAccessToken(),
    refreshAccessToken: () => manager.refreshAccessToken(),
  });
  manager = createSessionManager(client, storage);
  return { manager, client, storage };
}

beforeEach(() => useSession.setState({ status: 'loading', user: null, accessToken: null }));

describe('session manager', () => {
  it('restores a session from the stored refresh token', async () => {
    const fetchImpl = jest.fn().mockResolvedValue(json(200, session(1)));
    const { manager, storage } = setup(fetchImpl);
    await manager.restore();
    expect(useSession.getState()).toMatchObject({ status: 'signedIn', accessToken: 'at-1', user });
    expect(storage.value).toBe('rt-1');
    expect(JSON.parse(fetchImpl.mock.calls[0][1].body)).toEqual({ refreshToken: 'rt-0' });
    expect(fetchImpl.mock.calls[0][1].headers.Authorization).toBeUndefined();
  });

  it('is signed out with no stored token, without calling the server', async () => {
    const fetchImpl = jest.fn();
    const { manager } = setup(fetchImpl, memoryStorage(null));
    await manager.restore();
    expect(useSession.getState().status).toBe('signedOut');
    expect(fetchImpl).not.toHaveBeenCalled();
  });

  it('runs one refresh for many concurrent 401s, then retries each request', async () => {
    useSession.setState({ status: 'signedIn', user, accessToken: 'expired' });
    let refreshes = 0;
    const fetchImpl = jest.fn(async (url: string, init: RequestInit) => {
      if (url.endsWith('/auth/refresh')) {
        refreshes += 1;
        await new Promise((r) => setTimeout(r, 10));
        return json(200, session(2));
      }
      const auth = (init.headers as Record<string, string>).Authorization;
      return auth === 'Bearer at-2' ? json(200, { ok: true }) : json(401, { status: 401 });
    });
    const { client } = setup(fetchImpl as unknown as jest.Mock);
    const schema = z.object({ ok: z.boolean() });

    const results = await Promise.all([
      client.request('/groups', { schema }),
      client.request('/me', { schema }),
      client.request('/groups/x', { schema }),
    ]);
    expect(results).toEqual([{ ok: true }, { ok: true }, { ok: true }]);
    expect(refreshes).toBe(1);
  });

  it('ends the session when the server rejects the refresh token', async () => {
    const fetchImpl = jest.fn().mockResolvedValue(json(401, { status: 401, detail: 'Session expired' }));
    const { manager, storage } = setup(fetchImpl);
    await manager.restore();
    expect(useSession.getState().status).toBe('signedOut');
    expect(storage.value).toBeNull();
  });

  it('keeps the refresh token when the server is unreachable', async () => {
    const fetchImpl = jest.fn().mockRejectedValue(new TypeError('Network request failed'));
    const { manager, storage } = setup(fetchImpl);
    await manager.restore();
    expect(useSession.getState().status).toBe('signedOut');
    expect(storage.value).toBe('rt-0');
  });

  it('opens offline with the profile saved at the last sign-in, then gets a token once online', async () => {
    const storage = Object.assign(memoryStorage('rt-0'), {
      user: JSON.stringify(user) as string | null,
      getUser: async () => storage.user,
      setUser: async (json: string) => {
        storage.user = json;
      },
    });
    const fetchImpl = jest
      .fn()
      .mockRejectedValueOnce(new TypeError('Network request failed'))
      .mockResolvedValueOnce(json(200, session(1)))
      .mockResolvedValueOnce(json(200, { ok: true }));
    const { manager, client } = setup(fetchImpl, storage);
    await manager.restore();
    expect(useSession.getState()).toMatchObject({
      status: 'signedIn',
      user: { id: 'u1' },
      accessToken: null,
    });

    await client.request('/groups', { schema: z.object({ ok: z.boolean() }) });
    expect(fetchImpl.mock.calls[1][0]).toBe('http://api.test/api/v1/auth/refresh');
    expect(fetchImpl.mock.calls[2][1].headers.Authorization).toBe('Bearer at-1');
    expect(useSession.getState().accessToken).toBe('at-1');
  });

  it('signs out locally even when offline', async () => {
    const fetchImpl = jest
      .fn()
      .mockResolvedValueOnce(json(200, session(1)))
      .mockRejectedValueOnce(new TypeError('offline'));
    const { manager, storage } = setup(fetchImpl, memoryStorage(null));
    await manager.signIn('yash@example.test', 'udaipur-trip-2026');
    expect(useSession.getState().status).toBe('signedIn');
    await manager.signOut();
    expect(useSession.getState()).toMatchObject({ status: 'signedOut', accessToken: null, user: null });
    expect(storage.value).toBeNull();
  });
});
