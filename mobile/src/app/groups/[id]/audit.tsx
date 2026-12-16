import { useLocalSearchParams } from 'expo-router';
import { FlatList, RefreshControl, StyleSheet } from 'react-native';
import { ActivityIndicator, List } from 'react-native-paper';

import { EmptyState } from '@/components/EmptyState';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { auditActionLabel } from '@/features/dashboard/format';
import { useAuditLog } from '@/features/dashboard/queries';
import { formatMessageTime } from '@/lib/dates';

/** Admin: every recorded action in the group, newest first. Read-only; nothing here can be changed. */
export default function AuditLogScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const log = useAuditLog(id);

  if (!log.data) {
    return (
      <Screen>
        <LoadingView error={log.error} onRetry={() => void log.refetch()} />
      </Screen>
    );
  }
  const items = log.data.pages.flatMap((p) => p.items);

  return (
    <Screen>
      <FlatList
        data={items}
        keyExtractor={(e) => e.id}
        contentContainerStyle={items.length === 0 ? styles.empty : undefined}
        refreshControl={<RefreshControl refreshing={log.isRefetching} onRefresh={() => void log.refetch()} />}
        onEndReached={() => {
          if (log.hasNextPage && !log.isFetchingNextPage) void log.fetchNextPage();
        }}
        ListFooterComponent={log.isFetchingNextPage ? <ActivityIndicator style={styles.more} /> : undefined}
        ListEmptyComponent={
          <EmptyState icon="history" title="No entries" message="Nothing has been recorded yet." />
        }
        renderItem={({ item }) => (
          <List.Item
            title={auditActionLabel(item.action)}
            description={`${item.actor ?? 'TripLedger'} · ${formatMessageTime(item.at)}`}
            left={(p) => <List.Icon {...p} icon="history" />}
          />
        )}
      />
    </Screen>
  );
}

const styles = StyleSheet.create({
  empty: { flexGrow: 1 },
  more: { margin: 16 },
});
