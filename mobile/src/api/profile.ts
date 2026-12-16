import type { ApiClient } from './client';
import { z } from 'zod';

import { NoContent, UserSchema } from './schemas';

export const DeletionCheckSchema = z.object({ canDelete: z.boolean(), blockers: z.array(z.string()) });
export type DeletionCheck = z.infer<typeof DeletionCheckSchema>;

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
    /** What stops this account from being deleted right now (e.g. being a group's only admin). */
    deletionCheck: () => client.request('/me/deletion-check', { schema: DeletionCheckSchema }),
    /**
     * Erases the account's personal data and signs out everywhere. Expenses and payments stay in the groups under
     * the member's name: other people's balances depend on them.
     */
    deleteAccount: (password: string) =>
      client.request('/me/delete', { method: 'POST', body: { password }, schema: NoContent }),
  };
}
