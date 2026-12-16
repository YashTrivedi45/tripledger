import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { type RecordPaymentInput, settlementApi, type StartUpiInput } from '@/api/settlement';
import { useInvalidateFinance } from '@/features/finance/queries';

export const settlement = settlementApi(api);

export const settlementKeys = {
  current: (groupId: string) => ['finance', groupId, 'settlement'] as const,
  payments: (groupId: string) => ['finance', groupId, 'payments'] as const,
  upiLink: (groupId: string, paymentId: string) => ['finance', groupId, 'upi-link', paymentId] as const,
  upiId: (groupId: string, memberId: string) => ['finance', groupId, 'upi-id', memberId] as const,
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

export type PaymentAction =
  | { id: string; action: 'confirm' }
  | { id: string; action: 'cancel'; reason?: string }
  | { id: string; action: 'claim'; utr?: string }
  | { id: string; action: 'dispute'; reason: string };

export function usePaymentAction(groupId: string) {
  const refresh = useRefresh(groupId);
  return useMutation({
    mutationFn: (a: PaymentAction) => {
      switch (a.action) {
        case 'confirm':
          return settlement.confirmPayment(groupId, a.id);
        case 'cancel':
          return settlement.cancelPayment(groupId, a.id, a.reason);
        case 'claim':
          return settlement.claimPayment(groupId, a.id, a.utr ? { utr: a.utr } : {});
        case 'dispute':
          return settlement.disputePayment(groupId, a.id, a.reason);
      }
    },
    onSettled: refresh,
  });
}

/** Starts a UPI payment (reserves the amount); then open its link. */
export function useStartUpi(groupId: string) {
  const refresh = useRefresh(groupId);
  return useMutation({
    mutationFn: ({ input, key }: { input: StartUpiInput; key: string }) =>
      settlement.startUpi(groupId, input, key),
    onSettled: refresh,
  });
}

export const useUpiLink = (groupId: string, paymentId: string | null) =>
  useQuery({
    queryKey: settlementKeys.upiLink(groupId, paymentId ?? ''),
    queryFn: () => settlement.upiLink(groupId, paymentId!),
    enabled: !!paymentId,
    staleTime: 60_000,
  });

export const useUpiId = (groupId: string, memberId: string) =>
  useQuery({
    queryKey: settlementKeys.upiId(groupId, memberId),
    queryFn: () => settlement.upiId(groupId, memberId),
  });

export function useSetUpiId(groupId: string, memberId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (upiVpa: string) => settlement.setUpiId(groupId, memberId, upiVpa),
    onSuccess: (data) => qc.setQueryData(settlementKeys.upiId(groupId, memberId), data),
  });
}

export function usePublishSettlement(groupId: string) {
  const refresh = useRefresh(groupId);
  return useMutation({
    mutationFn: (settlementId: string) => settlement.publish(groupId, settlementId),
    onSettled: refresh,
  });
}
