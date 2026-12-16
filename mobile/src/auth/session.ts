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
    await storage.setUser?.(JSON.stringify(session.user));
    useSession.setState({ status: 'signedIn', user: session.user, accessToken: session.accessToken });
  }

  /** The profile saved at the last sign-in, so the app can open offline. */
  async function cachedUser(): Promise<User | null> {
    try {
      const raw = await storage.getUser?.();
      const parsed = raw ? UserSchema.safeParse(JSON.parse(raw)) : null;
      return parsed?.success ? parsed.data : null;
    } catch {
      return null;
    }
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
    /** Opened offline, the app is signed in without an access token: the first request online fetches one. */
    async getAccessToken() {
      const { status, accessToken } = useSession.getState();
      if (accessToken || status !== 'signedIn') return accessToken;
      return this.refreshAccessToken();
    },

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
        // Server unreachable (a rejected token would have signed us out). With the profile from the last sign-in
        // the app opens on its saved data and refreshes once online; without it, show sign-in. Either way the
        // stored refresh token is kept, so the next attempt can succeed.
        const user = await cachedUser();
        useSession.setState(user ? { status: 'signedIn', user, accessToken: null } : { status: 'signedOut' });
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
      void storage.setUser?.(JSON.stringify(user));
    },

    async refreshProfile() {
      const user = await client.request('/me', { schema: UserSchema });
      this.setUser(user);
      return user;
    },

    /** The account was deleted on the server: its tokens are already revoked, so just forget them here. */
    forgetDeletedAccount: () => endLocally(),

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
