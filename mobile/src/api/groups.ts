import { z } from 'zod';

import type { ApiClient } from './client';
import {
  GroupSchema,
  InvitationPreviewSchema,
  InvitationSchema,
  MemberSchema,
  NoContent,
  type Role,
} from './schemas';

export interface CreateGroupInput {
  name: string;
  description?: string;
  startDate?: string;
  endDate?: string;
  currency?: string;
  fundEnabled?: boolean;
  /** Decimal string, e.g. "5000". */
  targetPerMember?: string;
}

export function groupsApi(client: ApiClient) {
  const g = (id: string) => `/groups/${encodeURIComponent(id)}`;
  return {
    list: () => client.request('/groups', { schema: z.array(GroupSchema) }),
    get: (id: string) => client.request(g(id), { schema: GroupSchema }),
    create: (input: CreateGroupInput, idempotencyKey: string) =>
      client.request('/groups', { method: 'POST', body: input, schema: GroupSchema, idempotencyKey }),
    update: (id: string, patch: Partial<CreateGroupInput> & { version?: number }) =>
      client.request(g(id), { method: 'PATCH', body: patch, schema: GroupSchema }),

    members: (id: string) => client.request(`${g(id)}/members`, { schema: z.array(MemberSchema) }),
    addMembers: (id: string, members: { displayName: string; aliases?: string[] }[]) =>
      client.request(`${g(id)}/members`, {
        method: 'POST',
        body: { members },
        schema: z.array(MemberSchema),
      }),
    updateMember: (
      id: string,
      memberId: string,
      patch: { displayName?: string; aliases?: string[]; role?: Role; version?: number },
    ) =>
      client.request(`${g(id)}/members/${encodeURIComponent(memberId)}`, {
        method: 'PATCH',
        body: patch,
        schema: MemberSchema,
      }),
    removeMember: (id: string, memberId: string) =>
      client.request(`${g(id)}/members/${encodeURIComponent(memberId)}`, {
        method: 'DELETE',
        schema: NoContent,
      }),

    createInvitation: (id: string, input: { placeholderMemberId?: string } = {}) =>
      client.request(`${g(id)}/invitations`, { method: 'POST', body: input, schema: InvitationSchema }),
    invitations: (id: string) =>
      client.request(`${g(id)}/invitations`, { schema: z.array(InvitationSchema) }),
    revokeInvitation: (id: string, invitationId: string) =>
      client.request(`${g(id)}/invitations/${encodeURIComponent(invitationId)}`, {
        method: 'DELETE',
        schema: NoContent,
      }),

    previewInvitation: (code: string) =>
      client.request(`/invitations/${encodeURIComponent(code)}`, { schema: InvitationPreviewSchema }),
    acceptInvitation: (code: string, input: { claimMemberId?: string; displayName?: string }) =>
      client.request(`/invitations/${encodeURIComponent(code)}/accept`, {
        method: 'POST',
        body: input,
        schema: GroupSchema,
      }),
  };
}
