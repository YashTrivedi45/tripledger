import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';

import { api } from '@/api';
import { type ContributionInput, type ExpenseInput, type ExpenseStatus, financeApi } from '@/api/finance';

export const finance = financeApi(api);

export const financeKeys = {
  summary: ['finance', 'me'] as const,
  group: (groupId: string) => ['finance', groupId] as const,
  expenses: (groupId: string, filter: string) => ['finance', groupId, 'expenses', filter] as const,
  expense: (groupId: string, id: string) => ['finance', groupId, 'expense', id] as const,
  fund: (groupId: string) => ['finance', groupId, 'fund'] as const,
  fundTransactions: (groupId: string) => ['finance', groupId, 'fund', 'transactions'] as const,
  contributions: (groupId: string) => ['finance', groupId, 'contributions'] as const,
  balances: (groupId: string) => ['finance', groupId, 'balances'] as const,
  reconciliation: (groupId: string) => ['finance', groupId, 'reconciliation'] as const,
};

export const useFinanceSummary = () => useQuery({ queryKey: financeKeys.summary, queryFn: finance.summary });

export const useExpenses = (groupId: string, status?: ExpenseStatus[]) =>
  useQuery({
    queryKey: financeKeys.expenses(groupId, status?.join(',') ?? 'all'),
    queryFn: () => finance.expenses(groupId, status),
  });

export const useExpense = (groupId: string, id: string) =>
  useQuery({
    queryKey: financeKeys.expense(groupId, id),
    queryFn: () => finance.expense(groupId, id),
    enabled: id !== '',
  });

export const useFund = (groupId: string) =>
  useQuery({ queryKey: financeKeys.fund(groupId), queryFn: () => finance.fund(groupId) });

export const useFundTransactions = (groupId: string) =>
  useQuery({
    queryKey: financeKeys.fundTransactions(groupId),
    queryFn: () => finance.fundTransactions(groupId),
  });

export const useContributions = (groupId: string) =>
  useQuery({ queryKey: financeKeys.contributions(groupId), queryFn: () => finance.contributions(groupId) });

export const useBalances = (groupId: string) =>
  useQuery({ queryKey: financeKeys.balances(groupId), queryFn: () => finance.balances(groupId) });

export const useReconciliation = (groupId: string, enabled: boolean) =>
  useQuery({
    queryKey: financeKeys.reconciliation(groupId),
    queryFn: () => finance.reconciliation(groupId),
    enabled,
  });

/** Every money change refreshes everything money-related for the group, plus the Expenses tab. */
export function useInvalidateFinance() {
  const qc = useQueryClient();
  return (groupId: string) =>
    Promise.all([
      qc.invalidateQueries({ queryKey: financeKeys.group(groupId) }),
      qc.invalidateQueries({ queryKey: financeKeys.summary }),
      qc.invalidateQueries({ queryKey: ['dashboard'] }),
    ]);
}

export function useCreateExpense(groupId: string) {
  const invalidate = useInvalidateFinance();
  return useMutation({
    mutationFn: ({ input, idempotencyKey }: { input: ExpenseInput; idempotencyKey: string }) =>
      finance.createExpense(groupId, input, idempotencyKey),
    onSuccess: () => void invalidate(groupId),
  });
}

export function useCorrectExpense(groupId: string, expenseId: string) {
  const invalidate = useInvalidateFinance();
  return useMutation({
    mutationFn: ({
      input,
      reason,
      idempotencyKey,
    }: {
      input: ExpenseInput;
      reason: string;
      idempotencyKey: string;
    }) => finance.correctExpense(groupId, expenseId, input, reason, idempotencyKey),
    onSuccess: () => void invalidate(groupId),
  });
}

export type ExpenseActionInput = { action: 'CONFIRM' } | { action: 'REJECT' | 'REVERSE'; reason?: string };

export function useExpenseAction(groupId: string, expenseId: string) {
  const qc = useQueryClient();
  const invalidate = useInvalidateFinance();
  return useMutation({
    mutationFn: (a: ExpenseActionInput) => {
      switch (a.action) {
        case 'CONFIRM':
          return finance.confirmExpense(groupId, expenseId);
        case 'REJECT':
          return finance.rejectExpense(groupId, expenseId, a.reason);
        case 'REVERSE':
          return finance.reverseExpense(groupId, expenseId, a.reason ?? '');
      }
    },
    onSuccess: (e) => {
      qc.setQueryData(financeKeys.expense(groupId, expenseId), e);
      void invalidate(groupId);
    },
  });
}

export function useCreateContribution(groupId: string) {
  const invalidate = useInvalidateFinance();
  return useMutation({
    mutationFn: ({ input, idempotencyKey }: { input: ContributionInput; idempotencyKey: string }) =>
      finance.createContribution(groupId, input, idempotencyKey),
    onSuccess: () => void invalidate(groupId),
  });
}

export function useContributionAction(groupId: string) {
  const invalidate = useInvalidateFinance();
  return useMutation({
    mutationFn: ({
      id,
      action,
      reason,
    }: {
      id: string;
      action: 'CONFIRM' | 'REJECT' | 'REVERSE';
      reason?: string;
    }) => {
      switch (action) {
        case 'CONFIRM':
          return finance.confirmContribution(groupId, id);
        case 'REJECT':
          return finance.rejectContribution(groupId, id, reason);
        case 'REVERSE':
          return finance.reverseContribution(groupId, id, reason ?? '');
      }
    },
    onSuccess: () => void invalidate(groupId),
  });
}
