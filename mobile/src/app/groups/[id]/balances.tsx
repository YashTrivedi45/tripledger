import { useLocalSearchParams } from 'expo-router';
import { RefreshControl, ScrollView, StyleSheet } from 'react-native';
import { Card, List, Text } from 'react-native-paper';

import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { useBalances, useInvalidateFinance, useReconciliation } from '@/features/finance/queries';
import { useGroup } from '@/features/groups/queries';
import { formatMoney } from '@/lib/money';

export default function BalancesScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const group = useGroup(id);
  const balances = useBalances(id);
  const isAdmin = group.data?.me?.role === 'ADMIN';
  const recon = useReconciliation(id, isAdmin);
  const invalidate = useInvalidateFinance();

  if (!group.data || !balances.data) {
    return (
      <Screen>
        <LoadingView error={group.error ?? balances.error} onRetry={() => void invalidate(id)} />
      </Screen>
    );
  }
  const b = balances.data;
  const cur = group.data.currency;

  return (
    <Screen>
      <ScrollView
        contentContainerStyle={styles.content}
        refreshControl={
          <RefreshControl refreshing={balances.isRefetching} onRefresh={() => void invalidate(id)} />
        }
      >
        <Text variant="bodyMedium">
          Positive: the group owes them. Negative: they owe the group. Only confirmed expenses and
          contributions count.
        </Text>
        {b.members.map((m) => (
          <List.Item
            key={m.member.id}
            title={m.member.displayName}
            description={`Paid ${formatMoney(m.paidPersonally, cur)} · gave ${formatMoney(m.contributed, cur)} · share ${formatMoney(m.share, cur)}`}
            right={() => (
              <Text variant="titleMedium" style={Number(m.net) < 0 ? styles.owes : undefined}>
                {formatMoney(m.net, cur, { signed: true })}
              </Text>
            )}
          />
        ))}
        {!b.complete && (
          <Text variant="bodySmall">You can see your own balance. An admin can share everyone&apos;s.</Text>
        )}
        {b.totals && (
          <Card>
            <Card.Title title="Totals" />
            <Card.Content>
              <Text>Spent: {formatMoney(b.totals.totalExpenses, cur)}</Text>
              <Text>Fund balance: {formatMoney(b.fundBalance, cur)}</Text>
              <Text>To receive: {formatMoney(b.totals.totalReceivable, cur)}</Text>
              <Text>To pay: {formatMoney(b.totals.totalPayable, cur)}</Text>
            </Card.Content>
          </Card>
        )}
        {isAdmin && recon.data && (
          <Card>
            <Card.Title
              title="Reconciliation"
              subtitle={recon.data.ok ? 'Everything adds up' : 'Mismatch: contact support'}
              left={(p) => <List.Icon {...p} icon={recon.data.ok ? 'check-decagram' : 'alert'} />}
            />
            <Card.Content>
              <Text>Expenses register: {formatMoney(recon.data.registerExpenses, cur)}</Text>
              <Text>Contributions register: {formatMoney(recon.data.registerContributions, cur)}</Text>
              <Text>Ledger entries: {recon.data.ledgerSeq}</Text>
            </Card.Content>
          </Card>
        )}
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 8 },
  owes: { color: '#B3261E' },
});
