import { useQueryClient } from '@tanstack/react-query';
import { useRouter } from 'expo-router';
import { FlatList, RefreshControl, StyleSheet } from 'react-native';
import { Button, List } from 'react-native-paper';

import type { AppNotification } from '@/api/notifications';
import { EmptyState } from '@/components/EmptyState';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { ServerStatus } from '@/components/ServerStatus';
import { HomeSummary } from '@/features/dashboard/HomeSummary';
import { dashboardKeys } from '@/features/dashboard/queries';
import { useMarkRead, useNotificationFeed } from '@/features/notifications/queries';
import { notificationHref } from '@/features/notifications/routes';
import { formatMessageTime } from '@/lib/dates';

const ICONS: Record<string, string> = {
  CONFIRMATION_REQUEST: 'check-circle-outline',
  EXPENSE_CONFIRMED: 'receipt',
  CONTRIBUTION: 'piggy-bank-outline',
  PAYMENT_RECEIVED: 'cash-check',
  PAYMENT_DISPUTED: 'alert-circle-outline',
  SETTLEMENT_CHANGED: 'scale-balance',
  PAYMENT_REMINDER: 'bell-ring-outline',
  EXPORT_READY: 'file-excel',
};

/** What needs you and what changed, across all your trips. */
export default function ActivityScreen() {
  const router = useRouter();
  const feed = useNotificationFeed();
  const markRead = useMarkRead();
  const qc = useQueryClient();

  if (!feed.data) {
    return (
      <Screen>
        <ServerStatus />
        <LoadingView error={feed.error} onRetry={() => void feed.refetch()} />
      </Screen>
    );
  }
  const items = feed.data.pages.flatMap((p) => p.items);
  const unread = feed.data.pages[0]?.unread ?? 0;

  const open = (n: AppNotification) => {
    if (!n.read) markRead.mutate([n.id]);
    const href = notificationHref(n.data);
    if (href) router.push(href as never);
  };

  return (
    <Screen>
      <FlatList
        data={items}
        keyExtractor={(n) => n.id}
        contentContainerStyle={items.length === 0 ? styles.empty : undefined}
        refreshControl={
          <RefreshControl
            refreshing={feed.isRefetching}
            onRefresh={() => {
              void feed.refetch();
              void qc.invalidateQueries({ queryKey: dashboardKeys.home });
            }}
          />
        }
        ListHeaderComponent={
          <>
            <ServerStatus />
            <HomeSummary />
            {unread > 0 && (
              <Button style={styles.markAll} onPress={() => markRead.mutate(undefined)}>
                Mark all read ({unread})
              </Button>
            )}
          </>
        }
        ListEmptyComponent={
          <EmptyState
            icon="bell-outline"
            title="Nothing yet"
            message="Expenses to confirm, payments to make or confirm, and settle-up updates will appear here."
          />
        }
        renderItem={({ item }) => (
          <List.Item
            title={item.title}
            description={`${item.body}\n${formatMessageTime(item.createdAt)}`}
            descriptionNumberOfLines={4}
            titleStyle={item.read ? undefined : styles.unread}
            left={(p) => <List.Icon {...p} icon={ICONS[item.type] ?? 'bell-outline'} />}
            onPress={() => open(item)}
            accessibilityLabel={`${item.read ? '' : 'Unread. '}${item.title}. ${item.body}`}
          />
        )}
        onEndReached={() => {
          if (feed.hasNextPage && !feed.isFetchingNextPage) void feed.fetchNextPage();
        }}
      />
    </Screen>
  );
}

const styles = StyleSheet.create({
  empty: { flexGrow: 1 },
  unread: { fontWeight: 'bold' },
  markAll: { alignSelf: 'flex-end' },
});
