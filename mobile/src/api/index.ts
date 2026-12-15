import { createSessionManager } from '@/auth/session';
import { tokenStorage } from '@/auth/tokenStorage';
import { env } from '@/config/env';

import { createApiClient } from './client';

// The client and the session manager need each other: the client asks the session for tokens and the session
// uses the client to sign in and refresh. Late binding through these functions avoids a construction cycle.
export const api = createApiClient({
  baseUrl: env.apiUrl,
  getAccessToken: () => sessionManager.getAccessToken(),
  refreshAccessToken: () => sessionManager.refreshAccessToken(),
});

export const sessionManager = createSessionManager(api, tokenStorage);

export { ApiError } from './errors';
