import type { ApiClient } from './client';
import { NoContent, UserSchema } from './schemas';

export function profileApi(client: ApiClient) {
  return {
    /** Omitted fields are unchanged; an empty string clears phone or UPI ID. */
    update: (patch: { displayName?: string; phone?: string; upiVpa?: string }) =>
      client.request('/me', { method: 'PATCH', body: patch, schema: UserSchema }),
    changePassword: (currentPassword: string, newPassword: string) =>
      client.request('/me/password', {
        method: 'POST',
        body: { currentPassword, newPassword },
        schema: NoContent,
      }),
  };
}
