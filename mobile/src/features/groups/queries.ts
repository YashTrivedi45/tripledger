import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { type CreateGroupInput, groupsApi } from '@/api/groups';

export const groups = groupsApi(api);

export const groupKeys = {
  all: ['groups'] as const,
  detail: (id: string) => ['groups', id] as const,
  members: (id: string) => ['groups', id, 'members'] as const,
  invitations: (id: string) => ['groups', id, 'invitations'] as const,
};

export const useGroups = () => useQuery({ queryKey: groupKeys.all, queryFn: groups.list });

export const useGroup = (id: string) =>
  useQuery({ queryKey: groupKeys.detail(id), queryFn: () => groups.get(id) });

export const useMembers = (id: string) =>
  useQuery({ queryKey: groupKeys.members(id), queryFn: () => groups.members(id) });

export function useCreateGroup() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ input, idempotencyKey }: { input: CreateGroupInput; idempotencyKey: string }) =>
      groups.create(input, idempotencyKey),
    onSuccess: (group) => {
      qc.setQueryData(groupKeys.detail(group.id), group);
      void qc.invalidateQueries({ queryKey: groupKeys.all, exact: true });
    },
  });
}

/** Invalidates everything cached for one group (details, members, invitations). */
export function useInvalidateGroup() {
  const qc = useQueryClient();
  return (id: string) => qc.invalidateQueries({ queryKey: groupKeys.detail(id) });
}
