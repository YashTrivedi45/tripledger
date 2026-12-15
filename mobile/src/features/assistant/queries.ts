import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { assistantApi, type Extraction, type ProposalEdits } from '@/api/assistant';
import { useInvalidateFinance } from '@/features/finance/queries';

export const assistant = assistantApi(api);

export const assistantKeys = {
  group: (groupId: string) => ['assistant', groupId] as const,
};

/**
 * Assistant cards of a group. {@code cardVersion} changes whenever a new assistant message arrives in the chat, so
 * the list is fetched again exactly when there is something new.
 */
export const useExtractions = (groupId: string, cardVersion: string) =>
  useQuery({
    queryKey: [...assistantKeys.group(groupId), cardVersion],
    queryFn: () => assistant.list(groupId),
  });

type Action =
  | { type: 'answer'; id: string; value: string }
  | { type: 'confirm'; id: string; edits?: ProposalEdits }
  | { type: 'reject'; id: string };

export function useAssistantAction(groupId: string) {
  const qc = useQueryClient();
  const invalidateFinance = useInvalidateFinance();
  return useMutation({
    mutationFn: (a: Action): Promise<Extraction> => {
      switch (a.type) {
        case 'answer':
          return assistant.answer(groupId, a.id, a.value);
        case 'confirm':
          return assistant.confirm(groupId, a.id, a.edits);
        case 'reject':
          return assistant.reject(groupId, a.id);
      }
    },
    onSuccess: (x) => {
      void qc.invalidateQueries({ queryKey: assistantKeys.group(groupId) });
      if (x.result) invalidateFinance(groupId);
    },
  });
}
