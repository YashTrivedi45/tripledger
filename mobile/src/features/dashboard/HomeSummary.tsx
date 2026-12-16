import { useRouter } from 'expo-router';
import { StyleSheet, View } from 'react-native';
import { Card, List, Text } from 'react-native-paper';

import type { HomeDashboard } from '@/api/dashboard';
import { formatMoney } from '@/lib/money';

import { useHomeDashboard } from './queries';

/** Across all my trips: what I am owed, what I owe (per currency), and which trips need me. */
export function HomeSummary() {
  const home = useHomeDashboard();
  if (!home.data || home.data.groups.length === 0) return null;
  return <HomeSummaryView data={home.data} />;
}

export function HomeSummaryView({ data }: { data: HomeDashboard }) {
  const router = useRouter();
  const needs = data.groups.filter((g) => g.toConfirm + g.paymentsToConfirm > 0 || g.net !== '0.00');
  return (
    <Card style={styles.card}>
      <Card.Content style={styles.gap}>
        {data.totals.map((t) => (
          <View key={t.currency} style={styles.row}>
            <View>
              <Text variant="labelMedium">You are owed</Text>
              <Text variant="titleLarge">{formatMoney(t.toReceive, t.currency)}</Text>
            </View>
            <View style={styles.right}>
              <Text variant="labelMedium">You owe</Text>
              <Text variant="titleLarge">{formatMoney(t.toPay, t.currency)}</Text>
            </View>
          </View>
        ))}
        {data.pendingActions > 0 && (
          <Text variant="bodyMedium">
            {data.pendingActions} thing{data.pendingActions === 1 ? '' : 's'} to confirm
          </Text>
        )}
      </Card.Content>
      {needs.map((g) => {
        const waiting = g.toConfirm + g.paymentsToConfirm;
        const net = Number(g.net);
        const position =
          net > 0
            ? `owed ${formatMoney(g.net, g.currency)}`
            : net < 0
              ? `you owe ${formatMoney(g.net.replace('-', ''), g.currency)}`
              : 'settled';
        return (
          <List.Item
            key={g.groupId}
            title={g.name}
            description={waiting > 0 ? `${position} · ${waiting} to confirm` : position}
            left={(p) => <List.Icon {...p} icon={waiting > 0 ? 'alert-circle-outline' : 'wallet-outline'} />}
            onPress={() => router.push({ pathname: '/groups/[id]/dashboard', params: { id: g.groupId } })}
          />
        );
      })}
    </Card>
  );
}

const styles = StyleSheet.create({
  card: { margin: 12 },
  gap: { gap: 8 },
  row: { flexDirection: 'row', justifyContent: 'space-between' },
  right: { alignItems: 'flex-end' },
});
