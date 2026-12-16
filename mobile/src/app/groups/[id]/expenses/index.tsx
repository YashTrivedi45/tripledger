import { FlashList } from '@shopify/flash-list';
import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { RefreshControl, StyleSheet, View } from 'react-native';
import { Chip, FAB, List, Text } from 'react-native-paper';

import type { Expense, ExpenseStatus } from '@/api/finance';
import { EmptyState } from '@/components/EmptyState';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { CATEGORY_LABELS, payerLabel, STATUS_LABELS } from '@/features/finance/form';
import { useExpenses } from '@/features/finance/queries';
import { useGroup } from '@/features/groups/queries';
import { PendingSyncList } from '@/features/offline/PendingSyncList';
import { formatDate } from '@/lib/dates';
import { formatMoney } from '@/lib/money';

const FILTERS: { label: string; status?: ExpenseStatus[] }[] = [
  { label: 'All' },
  { label: 'Waiting', status: ['PROPOSED'] },
  { label: 'Confirmed', status: ['CONFIRMED'] },
  { label: 'Closed', status: ['REJECTED', 'REVERSED', 'SUPERSEDED'] },
];

export default function ExpenseListScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const [filter, setFilter] = useState(0);
  const group = useGroup(id);
  const expenses = useExpenses(id, FILTERS[filter]?.status);
  const writable = group.data?.status === 'ACTIVE' || group.data?.status === 'SETTLING';

  return (
    <Screen>
      <View style={styles.filters}>
        {FILTERS.map((f, i) => (
          <Chip key={f.label} selected={filter === i} onPress={() => setFilter(i)} compact>
            {f.label}
          </Chip>
        ))}
      </View>
      <PendingSyncList groupId={id} kind="expense" />
      {!expenses.data || !group.data ? (
        <LoadingView error={expenses.error ?? group.error} onRetry={() => void expenses.refetch()} />
      ) : expenses.data.length === 0 ? (
        <EmptyState icon="receipt" title="No expenses here" message="Tap + to record what someone paid." />
      ) : (
        <FlashList
          data={expenses.data}
          keyExtractor={(e) => e.id}
          refreshControl={
            <RefreshControl refreshing={expenses.isRefetching} onRefresh={() => void expenses.refetch()} />
          }
          renderItem={({ item }) => <ExpenseRow expense={item} groupId={id} />}
        />
      )}
      {writable && (
        <FAB
          icon="plus"
          style={styles.fab}
          accessibilityLabel="Add expense"
          onPress={() => router.push({ pathname: '/groups/[id]/expenses/new', params: { id } })}
        />
      )}
    </Screen>
  );
}

function ExpenseRow({ expense: e, groupId }: { expense: Expense; groupId: string }) {
  const closed = e.status !== 'CONFIRMED' && e.status !== 'PROPOSED';
  return (
    <List.Item
      title={e.description}
      titleStyle={closed ? styles.struck : undefined}
      description={`${payerLabel(e.fundingSources)} paid · ${formatDate(e.expenseDate)} · ${
        CATEGORY_LABELS[e.category as keyof typeof CATEGORY_LABELS] ?? e.category
      }${e.status === 'CONFIRMED' ? '' : ` · ${STATUS_LABELS[e.status] ?? e.status}`}`}
      right={() => (
        <Text variant="titleMedium" style={closed ? styles.struck : undefined}>
          {formatMoney(e.amount, e.currency)}
        </Text>
      )}
      left={(p) => (
        <List.Icon
          {...p}
          icon={e.status === 'PROPOSED' ? 'clock-outline' : closed ? 'close-circle-outline' : 'check'}
        />
      )}
      onPress={() =>
        router.push({
          pathname: '/groups/[id]/expenses/[expenseId]',
          params: { id: groupId, expenseId: e.id },
        })
      }
    />
  );
}

const styles = StyleSheet.create({
  filters: { flexDirection: 'row', gap: 6, padding: 12, flexWrap: 'wrap' },
  fab: { position: 'absolute', right: 16, bottom: 24 },
  struck: { textDecorationLine: 'line-through', opacity: 0.6 },
});
