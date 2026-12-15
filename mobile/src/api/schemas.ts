import { z } from 'zod';

/** Response shapes of the TripLedger API, validated at runtime. Money is always a decimal string. */

const isoDate = z.string().regex(/^\d{4}-\d{2}-\d{2}$/);
const money = z.string().regex(/^-?\d+(\.\d{1,2})?$/);

export const UserSchema = z.object({
  id: z.string(),
  email: z.string(),
  phone: z.string().nullable(),
  displayName: z.string(),
  upiVpa: z.string().nullable(),
  createdAt: z.string(),
});
export type User = z.infer<typeof UserSchema>;

export const SessionSchema = z.object({
  accessToken: z.string(),
  tokenType: z.literal('Bearer'),
  expiresIn: z.number(),
  refreshToken: z.string(),
  user: UserSchema,
});
export type Session = z.infer<typeof SessionSchema>;

export const GroupStatusSchema = z.enum(['ACTIVE', 'SETTLING', 'SETTLED', 'ARCHIVED', 'DELETED']);
export const RoleSchema = z.enum(['ADMIN', 'MEMBER']);
export type Role = z.infer<typeof RoleSchema>;

export const GroupSchema = z.object({
  id: z.string(),
  name: z.string(),
  description: z.string().nullable(),
  startDate: isoDate.nullable(),
  endDate: isoDate.nullable(),
  currency: z.string(),
  status: GroupStatusSchema,
  memberCount: z.number(),
  fund: z.object({
    enabled: z.boolean(),
    targetPerMember: money.nullable(),
    custodianMemberId: z.string().nullable(),
    dueDate: isoDate.nullable(),
  }),
  settings: z.object({ aiEnabled: z.boolean(), membersSeeAllBalances: z.boolean() }),
  me: z.object({ memberId: z.string(), role: RoleSchema, isCustodian: z.boolean() }).nullable(),
  createdAt: z.string(),
  updatedAt: z.string(),
  version: z.number(),
});
export type Group = z.infer<typeof GroupSchema>;

export const MemberSchema = z.object({
  id: z.string(),
  displayName: z.string(),
  aliases: z.array(z.string()),
  role: RoleSchema,
  status: z.enum(['ACTIVE', 'INACTIVE', 'REMOVED']),
  isPlaceholder: z.boolean(),
  isCustodian: z.boolean(),
  joinOrder: z.number(),
  joinedAt: z.string().nullable(),
  leftAt: z.string().nullable(),
  version: z.number(),
});
export type Member = z.infer<typeof MemberSchema>;

export const InvitationSchema = z.object({
  id: z.string(),
  code: z.string(),
  displayCode: z.string(),
  link: z.string(),
  placeholderMemberId: z.string().nullable(),
  maxUses: z.number(),
  uses: z.number(),
  expiresAt: z.string(),
  status: z.enum(['ACTIVE', 'REVOKED', 'USED_UP', 'EXPIRED']),
  createdAt: z.string(),
});
export type Invitation = z.infer<typeof InvitationSchema>;

export const InvitationPreviewSchema = z.object({
  groupId: z.string().nullable(),
  groupName: z.string(),
  startDate: isoDate.nullable(),
  endDate: isoDate.nullable(),
  memberCount: z.number(),
  invitedBy: z.string().nullable(),
  expiresAt: z.string(),
  reservedForPlaceholder: z.boolean(),
  claimablePlaceholders: z.array(z.object({ memberId: z.string(), displayName: z.string() })),
  alreadyMember: z.boolean(),
});
export type InvitationPreview = z.infer<typeof InvitationPreviewSchema>;

export const NoContent = z.undefined();
