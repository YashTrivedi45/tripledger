import { create } from 'zustand';

import type { ApiClient } from '@/api/client';
import { ApiError } from '@/api/errors';
import { NoContent, SessionSchema, type Session, type User, UserSchema } from '@/api/schemas';

import type { TokenStorage } from './tokenStorage';

export type AuthStatus = 'loading' | 'signedOut' | 'signedIn';

interface SessionState {
  status: AuthStatus;
  user: User | null;
  accessToken: string | null;
}

export const useSession = create<SessionState>(() => ({
  status: 'loading',
  user: null,
  accessToken: null,
}));

/**
 * Session lifecycle: sign in/up, restore on launch, refresh, sign out. Refreshes are single-flight: when several
 * requests hit 401 at once, one refresh runs and they all wait for it. (Refresh tokens rotate, and reusing an old
 * one revokes the whole session on the server, so parallel refreshes must never happen.)
 */
export function createSessionManager(client: ApiClient, storage: TokenStorage) {
  let inflight: Promise<string | null> | null = null;
  const beforeSignOut = new Set<() => Promise<void>>();

  async function adopt(session: Session) {
    await storage.setRefreshToken(session.refreshToken);
    useSession.setState({ status: 'signedIn', user: session.user, accessToken: session.accessToken });
  }

  async function endLocally() {
    await storage.clear();
    useSession.setState({ status: 'signedOut', user: null, accessToken: null });
  }

  async function doRefresh(): Promise<string | null> {
    const refreshToken = await storage.getRefreshToken();
    if (!refreshToken) {
      await endLocally();
      return null;
    }
    try {
      const session = await client.request('/auth/refresh', {
        method: 'POST',
        body: { refreshToken },
        schema: SessionSchema,
        auth: false,
      });
      await adopt(session);
      return session.accessToken;
    } catch (e) {
      // Only a definite rejection ends the session; offline or server errors keep the user signed in.
      if (e instanceof ApiError && e.kind === 'http' && e.status !== undefined && e.status < 500) {
        await endLocally();
      }
      return null;
    }
  }

  return {
    getAccessToken: async () => useSession.getState().accessToken,

    refreshAccessToken(): Promise<string | null> {
      inflight ??= doRefresh().finally(() => {
        inflight = null;
      });
      return inflight;
    },

    /** Called once at launch: restores the session from the stored refresh token. */
    async restore() {
      const refreshToken = await storage.getRefreshToken();
      if (!refreshToken) {
        useSession.setState({ status: 'signedOut' });
        return;
      }
      const token = await this.refreshAccessToken();
      if (!token && useSession.getState().status === 'loading') {
        // Server unreachable: show sign-in. The stored token is kept, so the next launch tries again.
        useSession.setState({ status: 'signedOut' });
      }
    },

    async signIn(email: string, password: string) {
      await adopt(
        await client.request('/auth/login', {
          method: 'POST',
          body: { email, password },
          schema: SessionSchema,
          auth: false,
        }),
      );
    },

    async register(input: { email: string; password: string; displayName: string }) {
      await adopt(
        await client.request('/auth/register', {
          method: 'POST',
          body: input,
          schema: SessionSchema,
          auth: false,
        }),
      );
    },

    setUser(user: User) {
      useSession.setState({ user });
    },

    async refreshProfile() {
      const user = await client.request('/me', { schema: UserSchema });
      useSession.setState({ user });
      return user;
    },

    /** Signs out this device; with everywhere=true, every device. Local sign-out happens even if offline. */
    /** Runs before signing out, while still signed in (e.g. to stop push to this phone). Returns an unsubscribe. */
    onBeforeSignOut(hook: () => Promise<void>) {
      beforeSignOut.add(hook);
      return () => {
        beforeSignOut.delete(hook);
      };
    },

    async signOut(everywhere = false) {
      for (const hook of beforeSignOut) {
        await hook().catch(() => undefined); // best effort: never block signing out
      }
      const refreshToken = await storage.getRefreshToken();
      try {
        if (everywhere) {
          await client.request('/auth/logout-all', { method: 'POST', schema: NoContent });
        } else {
          await client.request('/auth/logout', {
            method: 'POST',
            body: { refreshToken },
            schema: NoContent,
          });
        }
      } catch {
        // The server revokes on expiry anyway; never trap the user in a signed-in state.
      } finally {
        await endLocally();
      }
    },
  };
}
export type SessionManager = ReturnType<typeof createSessionManager>;
