import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { receiptsApi, uploadReceipt } from '@/api/receipts';

import { prepareReceiptImage } from './prepare';

export const receipts = receiptsApi(api);

const key = (groupId: string, expenseId: string) => ['receipts', groupId, expenseId] as const;

export const useExpenseReceipts = (groupId: string, expenseId: string) =>
  useQuery({ queryKey: key(groupId, expenseId), queryFn: () => receipts.forExpense(groupId, expenseId) });

/** View links expire in minutes, so they are fetched when needed and not kept. */
export const useReceiptView = (groupId: string, receiptId: string | null) =>
  useQuery({
    queryKey: ['receipts', groupId, 'view', receiptId],
    queryFn: () => receipts.view(groupId, receiptId!),
    enabled: receiptId !== null,
    staleTime: 60_000,
    gcTime: 60_000,
  });

export function useAddReceipt(groupId: string, expenseId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: async (photo: { uri: string; width: number; height: number }) => {
      const file = await prepareReceiptImage(photo.uri, photo);
      return uploadReceipt(receipts, groupId, expenseId, file);
    },
    onSuccess: () => qc.invalidateQueries({ queryKey: key(groupId, expenseId) }),
  });
}
