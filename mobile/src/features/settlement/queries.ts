import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { type RecordPaymentInput, settlementApi } from '@/api/settlement';
import { useInvalidateFinance } from '@/features/finance/queries';

export const settlement = settlementApi(api);

export const settlementKeys = {
  current: (groupId: string) => ['finance', groupId, 'settlement'] as const,
  payments: (groupId: string) => ['finance', groupId, 'payments'] as const,
};

export const useSettlement = (groupId: string) =>
  useQuery({ queryKey: settlementKeys.current(groupId), queryFn: () => settlement.current(groupId) });

export const usePayments = (groupId: string) =>
  useQuery({ queryKey: settlementKeys.payments(groupId), queryFn: () => settlement.payments(groupId) });

/** Any payment change can change balances and the plan: refresh all of the group's money data. */
function useRefresh(groupId: string) {
  const invalidate = useInvalidateFinance();
  const qc = useQueryClient();
  return async () => {
    await qc.invalidateQueries({ queryKey: settlementKeys.current(groupId) });
    await qc.invalidateQueries({ queryKey: settlementKeys.payments(groupId) });
    await invalidate(groupId);
  };
}

export function useRecordPayment(groupId: string) {
  const refresh = useRefresh(groupId);
  return useMutation({
    mutationFn: ({ input, key }: { input: RecordPaymentInput; key: string }) =>
      settlement.recordPayment(groupId, input, key),
    onSettled: refresh,
  });
}

export function usePaymentAction(groupId: string) {
  const refresh = useRefresh(groupId);
  return useMutation({
    mutationFn: ({ id, action }: { id: string; action: 'confirm' | 'cancel' }) =>
      action === 'confirm' ? settlement.confirmPayment(groupId, id) : settlement.cancelPayment(groupId, id),
    onSettled: refresh,
  });
}

export function usePublishSettlement(groupId: string) {
  const refresh = useRefresh(groupId);
  return useMutation({
    mutationFn: (settlementId: string) => settlement.publish(groupId, settlementId),
    onSettled: refresh,
  });
}
