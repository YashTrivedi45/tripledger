import { z } from 'zod';

/**
 * Client configuration. Only EXPO_PUBLIC_* variables are available in the app bundle and they are
 * inlined at build time, so never put secrets here. See mobile/.env.example.
 */
const EnvSchema = z.object({
  apiUrl: z.string().url(),
});

export type Env = z.infer<typeof EnvSchema>;

export function parseEnv(raw: Record<string, string | undefined>): Env {
  const result = EnvSchema.safeParse({ apiUrl: raw.EXPO_PUBLIC_API_URL });
  if (!result.success) {
    throw new Error(
      'Invalid app configuration: set EXPO_PUBLIC_API_URL (e.g. http://192.168.1.10:8080) in mobile/.env',
    );
  }
  return { apiUrl: result.data.apiUrl.replace(/\/+$/, '') };
}

// Static property access is required so Expo can inline the value at build time.
export const env: Env = parseEnv({ EXPO_PUBLIC_API_URL: process.env.EXPO_PUBLIC_API_URL });
