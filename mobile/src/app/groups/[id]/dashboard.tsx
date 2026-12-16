import { Stack, useLocalSearchParams, useRouter } from 'expo-router';
import { RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import { Button, Card, Chip, Divider, List, ProgressBar, Text } from 'react-native-paper';

import type { GroupDashboard } from '@/api/dashboard';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { categoryLabel, percentOf } from '@/features/dashboard/format';
import { useGroupDashboard } from '@/features/dashboard/queries';
import { useInvalidateFinance } from '@/features/finance/queries';
import { formatMoney } from '@/lib/money';

/** The trip at a glance: where I stand, where the money went, the fund, and for admins the books' health. */
export default function GroupDashboardScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const dash = useGroupDashboard(id);
  const invalidate = useInvalidateFinance();

  if (!dash.data) {
    return (
      <Screen>
        <LoadingView error={dash.error} onRetry={() => void dash.refetch()} />
      </Screen>
    );
  }
  const d = dash.data;
  const cur = d.group.currency;

  return (
    <Screen>
      <Stack.Screen options={{ title: d.group.name }} />
      <ScrollView
        contentContainerStyle={styles.content}
        refreshControl={
          <RefreshControl refreshing={dash.isRefetching} onRefresh={() => void invalidate(id)} />
        }
      >
        <MyPosition d={d} />
        <WhatWaits d={d} groupId={id} />
        <Spending d={d} />
        {d.fund.enabled && <FundCard d={d} />}
        {d.admin && <AdminOverview d={d} groupId={id} />}
        <Text variant="bodySmall" style={styles.muted}>
          {cur} · {d.group.memberCount} members · ledger entry #{d.group.ledgerSeq}
        </Text>
      </ScrollView>
    </Screen>
  );
}

function MyPosition({ d }: { d: GroupDashboard }) {
  const cur = d.group.currency;
  const net = Number(d.me.net);
  const headline = net > 0 ? 'The group owes you' : net < 0 ? 'You owe the group' : 'You are settled up';
  return (
    <Card>
      <Card.Content style={styles.gap}>
        <Text variant="labelLarge">{headline}</Text>
        {net !== 0 && <Text variant="displaySmall">{formatMoney(d.me.net.replace('-', ''), cur)}</Text>}
        <Line label="You paid" value={formatMoney(d.me.paidPersonally, cur)} />
        {d.fund.enabled && <Line label="You put in the fund" value={formatMoney(d.me.contributed, cur)} />}
        <Line label="Your share of expenses" value={formatMoney(d.me.share, cur)} />
        {d.me.settled !== '0.00' && (
          <Line label="Settled so far" value={formatMoney(d.me.settled, cur, { signed: true })} />
        )}
      </Card.Content>
    </Card>
  );
}

function WhatWaits({ d, groupId }: { d: GroupDashboard; groupId: string }) {
  const router = useRouter();
  const cur = d.group.currency;
  const a = d.actions;
  const confirm = a.expensesToConfirm + a.contributionsToConfirm;
  const nothing =
    confirm === 0 && a.paymentsToConfirm === 0 && a.paymentsToMake === 0 && a.toReceive === '0.00';
  return (
    <Card>
      <Card.Title title="What needs you" />
      <Card.Content>
        {nothing && <Text variant="bodyMedium">Nothing right now.</Text>}
        {a.expensesToConfirm > 0 && (
          <List.Item
            title={`${a.expensesToConfirm} expense${a.expensesToConfirm === 1 ? '' : 's'} to confirm`}
            left={(p) => <List.Icon {...p} icon="receipt" />}
            onPress={() => router.push({ pathname: '/groups/[id]/expenses', params: { id: groupId } })}
          />
        )}
        {a.contributionsToConfirm > 0 && (
          <List.Item
            title={`${a.contributionsToConfirm} fund payment${a.contributionsToConfirm === 1 ? '' : 's'} to confirm`}
            left={(p) => <List.Icon {...p} icon="piggy-bank-outline" />}
            onPress={() => router.push({ pathname: '/groups/[id]/fund', params: { id: groupId } })}
          />
        )}
        {(a.paymentsToMake > 0 || a.paymentsToConfirm > 0 || a.toReceive !== '0.00') && (
          <List.Item
            title={
              a.paymentsToMake > 0
                ? `Pay ${formatMoney(a.toPay, cur)} (${a.paymentsToMake} payment${a.paymentsToMake === 1 ? '' : 's'})`
                : a.paymentsToConfirm > 0
                  ? `${a.paymentsToConfirm} payment${a.paymentsToConfirm === 1 ? '' : 's'} to confirm`
                  : `${formatMoney(a.toReceive, cur)} coming to you`
            }
            description={
              a.paymentsToMake > 0 && a.toReceive !== '0.00'
                ? `${formatMoney(a.toReceive, cur)} coming to you`
                : undefined
            }
            left={(p) => <List.Icon {...p} icon="handshake-outline" />}
            onPress={() => router.push({ pathname: '/groups/[id]/settle', params: { id: groupId } })}
          />
        )}
      </Card.Content>
    </Card>
  );
}

function Spending({ d }: { d: GroupDashboard }) {
  const cur = d.group.currency;
  const s = d.spending;
  return (
    <Card>
      <Card.Title
        title={`Spent ${formatMoney(s.total, cur)}`}
        subtitle={`${s.count} confirmed expense${s.count === 1 ? '' : 's'} · your share ${formatMoney(s.myShare, cur)}`}
      />
      <Card.Content style={styles.gap}>
        {s.byCategory.length === 0 && <Text variant="bodyMedium">No confirmed expenses yet.</Text>}
        {s.byCategory.map((c) => (
          <View key={c.category} accessible accessibilityLabel={`${categoryLabel(c.category)} ${c.amount}`}>
            <View style={styles.row}>
              <Text variant="bodyMedium">{categoryLabel(c.category)}</Text>
              <Text variant="bodyMedium">{formatMoney(c.amount, cur)}</Text>
            </View>
            <ProgressBar progress={percentOf(c.amount, s.total) / 100} style={styles.bar} />
          </View>
        ))}
        {s.paidFromFund !== '0.00' && (
          <Text variant="bodySmall" style={styles.muted}>
            {formatMoney(s.paidFromFund, cur)} of it paid from the common fund
          </Text>
        )}
      </Card.Content>
    </Card>
  );
}

function FundCard({ d }: { d: GroupDashboard }) {
  const cur = d.group.currency;
  const f = d.fund;
  return (
    <Card>
      <Card.Title title={`Fund: ${formatMoney(f.balance, cur)} left`} />
      <Card.Content style={styles.gap}>
        <Line label="Collected" value={formatMoney(f.collected, cur)} />
        <Line label="Spent" value={formatMoney(f.spent, cur)} />
        {f.expected !== '0.00' && <Line label="Target" value={formatMoney(f.expected, cur)} />}
        <Line label="You put in" value={formatMoney(f.myContributed, cur)} />
        {f.myRemaining !== '0.00' && <Line label="Still to give" value={formatMoney(f.myRemaining, cur)} />}
      </Card.Content>
    </Card>
  );
}

function AdminOverview({ d, groupId }: { d: GroupDashboard; groupId: string }) {
  const router = useRouter();
  const cur = d.group.currency;
  const a = d.admin!;
  const r = a.reconciliation;
  return (
    <Card>
      <Card.Title title="Admin overview" />
      <Card.Content style={styles.gap}>
        <View style={styles.row}>
          <Text variant="bodyMedium">Books</Text>
          <Chip
            compact
            icon={r.ok ? 'check-decagram' : 'alert'}
            accessibilityLabel={r.ok ? 'Books reconcile' : 'Books do not reconcile'}
          >
            {r.ok ? 'Reconciled' : 'Does not reconcile'}
          </Chip>
        </View>
        <Line label="Total expenses" value={formatMoney(r.totalExpenses, cur)} />
        <Line label="Owed to members" value={formatMoney(r.totalReceivable, cur)} />
        <Line label="Owed by members" value={formatMoney(r.totalPayable, cur)} />
        {d.fund.enabled && <Line label="Fund balance" value={formatMoney(r.fundBalance, cur)} />}
        <Divider style={styles.divider} />
        <Line label="Expenses waiting for confirmation" value={String(a.proposedExpenses)} />
        <Line label="Fund payments waiting" value={String(a.proposedContributions)} />
        <Line label="Payments in progress" value={String(a.paymentsInProgress)} />
        {a.paymentsDisputed > 0 && <Line label="Disputed payments" value={String(a.paymentsDisputed)} />}
        {a.lastExport && (
          <Text variant="bodySmall" style={styles.muted}>
            Last export: {a.lastExport.status.toLowerCase()}
          </Text>
        )}
        <View style={styles.actions}>
          <Button
            mode="contained"
            icon="microsoft-excel"
            onPress={() => router.push({ pathname: '/groups/[id]/export', params: { id: groupId } })}
          >
            Export to Excel
          </Button>
          <Button
            mode="outlined"
            icon="history"
            onPress={() => router.push({ pathname: '/groups/[id]/audit', params: { id: groupId } })}
          >
            Audit log
          </Button>
        </View>
      </Card.Content>
    </Card>
  );
}

function Line({ label, value }: { label: string; value: string }) {
  return (
    <View style={styles.row}>
      <Text variant="bodyMedium">{label}</Text>
      <Text variant="bodyMedium">{value}</Text>
    </View>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  gap: { gap: 6 },
  row: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', gap: 12 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 8 },
  bar: { height: 6, borderRadius: 3, marginTop: 2 },
  divider: { marginVertical: 4 },
  muted: { opacity: 0.7 },
});
