import { useQuery } from '@tanstack/react-query';
import { z } from 'zod';

import { api } from './index';

/** Major API version this build of the app understands. */
export const SUPPORTED_API_VERSION = 1;

export const MetaSchema = z.object({
  name: z.string(),
  version: z.string(),
  apiVersion: z.number().int(),
  serverTime: z.string(),
});

export type Meta = z.infer<typeof MetaSchema>;

export const metaKeys = { all: ['meta'] as const };

export function useServerMeta() {
  return useQuery({
    queryKey: metaKeys.all,
    queryFn: ({ signal }) => api.request('/meta', { schema: MetaSchema, signal }),
    staleTime: 60_000,
    retry: 1,
  });
}
