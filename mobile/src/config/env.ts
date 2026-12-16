import { z } from 'zod';

/**
 * Client configuration. Only EXPO_PUBLIC_* variables are available in the app bundle and they are
 * inlined at build time, so never put secrets here. See mobile/.env.example.
 */
const EnvSchema = z.object({
  apiUrl: z.string().url(),
});

export type Env = z.infer<typeof EnvSchema>;

/** Release builds talk to the API over HTTPS only: tokens and money data never travel in clear text. */
export function parseEnv(raw: Record<string, string | undefined>, opts: { release?: boolean } = {}): Env {
  const result = EnvSchema.safeParse({ apiUrl: raw.EXPO_PUBLIC_API_URL });
  if (!result.success) {
    throw new Error(
      'Invalid app configuration: set EXPO_PUBLIC_API_URL (e.g. http://192.168.1.10:8080) in mobile/.env',
    );
  }
  if (opts.release && !result.data.apiUrl.startsWith('https://')) {
    throw new Error('Invalid app configuration: release builds need an https:// EXPO_PUBLIC_API_URL');
  }
  return { apiUrl: result.data.apiUrl.replace(/\/+$/, '') };
}

// Static property access is required so Expo can inline the value at build time.
export const env: Env = parseEnv(
  { EXPO_PUBLIC_API_URL: process.env.EXPO_PUBLIC_API_URL },
  { release: typeof __DEV__ !== 'undefined' && !__DEV__ },
);
