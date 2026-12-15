import { FlashList } from '@shopify/flash-list';
import { router } from 'expo-router';
import { RefreshControl } from 'react-native';
import { Badge, List, Text } from 'react-native-paper';

import { EmptyState } from '@/components/EmptyState';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { useFinanceSummary } from '@/features/finance/queries';
import { formatMoney } from '@/lib/money';

export default function ExpensesScreen() {
  const summary = useFinanceSummary();
  if (!summary.data) {
    return (
      <Screen>
        <LoadingView error={summary.error} onRetry={() => void summary.refetch()} />
      </Screen>
    );
  }
  if (summary.data.length === 0) {
    return (
      <Screen>
        <EmptyState
          icon="receipt"
          title="No groups yet"
          message="Create or join a group to track shared costs."
        />
      </Screen>
    );
  }
  return (
    <Screen>
      <FlashList
        data={summary.data}
        keyExtractor={(s) => s.groupId}
        refreshControl={
          <RefreshControl refreshing={summary.isRefetching} onRefresh={() => void summary.refetch()} />
        }
        renderItem={({ item }) => {
          const net = Number(item.net);
          return (
            <List.Item
              title={item.name}
              description={net > 0 ? 'The group owes you' : net < 0 ? 'You owe the group' : 'All square'}
              left={(p) => <List.Icon {...p} icon="wallet-outline" />}
              right={() => (
                <>
                  {item.awaitingMe > 0 && (
                    <Badge accessibilityLabel={`${item.awaitingMe} to confirm`}>{item.awaitingMe}</Badge>
                  )}
                  <Text variant="titleMedium">{formatMoney(item.net, item.currency, { signed: true })}</Text>
                </>
              )}
              onPress={() => router.push({ pathname: '/groups/[id]/expenses', params: { id: item.groupId } })}
            />
          );
        }}
      />
    </Screen>
  );
}
