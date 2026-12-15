import { env } from '@/config/env';

import { createApiClient } from './client';

export const api = createApiClient({ baseUrl: env.apiUrl });

export { ApiError } from './errors';
