import { router } from 'expo-router';
import { FlatList, RefreshControl, StyleSheet, View } from 'react-native';
import { Button, Chip, FAB, List } from 'react-native-paper';

import type { Group } from '@/api/schemas';
import { EmptyState } from '@/components/EmptyState';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { useGroups } from '@/features/groups/queries';
import { formatDateRange } from '@/lib/dates';

export default function GroupsScreen() {
  const { data, error, isPending, refetch, isRefetching } = useGroups();

  if (isPending || (error && !data)) {
    return (
      <Screen>
        <LoadingView error={error} onRetry={() => void refetch()} />
      </Screen>
    );
  }

  return (
    <Screen>
      <FlatList
        data={data}
        keyExtractor={(g) => g.id}
        refreshControl={<RefreshControl refreshing={isRefetching} onRefresh={() => void refetch()} />}
        contentContainerStyle={data.length === 0 ? styles.emptyContainer : styles.list}
        ListEmptyComponent={
          <View style={styles.empty}>
            <EmptyState
              icon="account-group"
              title="No groups yet"
              message="Create a trip group or join one with an invite code."
            />
            <Button mode="outlined" onPress={() => router.push('/join')}>
              Join with a code
            </Button>
          </View>
        }
        ListHeaderComponent={
          data.length > 0 ? (
            <Button style={styles.join} onPress={() => router.push('/join')}>
              Join with a code
            </Button>
          ) : undefined
        }
        renderItem={({ item }) => <GroupRow group={item} />}
      />
      <FAB icon="plus" label="New group" style={styles.fab} onPress={() => router.push('/groups/new')} />
    </Screen>
  );
}

function GroupRow({ group }: { group: Group }) {
  const dates = formatDateRange(group.startDate, group.endDate);
  return (
    <List.Item
      title={group.name}
      description={[`${group.memberCount} members`, dates].filter(Boolean).join(' · ')}
      left={(props) => <List.Icon {...props} icon="account-group" />}
      right={() =>
        group.status === 'ARCHIVED' ? (
          <Chip compact>Archived</Chip>
        ) : group.me?.role === 'ADMIN' ? (
          <Chip compact>Admin</Chip>
        ) : null
      }
      onPress={() => router.push({ pathname: '/groups/[id]', params: { id: group.id } })}
      accessibilityRole="button"
    />
  );
}

const styles = StyleSheet.create({
  list: { paddingBottom: 96 },
  emptyContainer: { flexGrow: 1 },
  empty: { flex: 1, alignItems: 'center', justifyContent: 'center', gap: 12 },
  join: { alignSelf: 'flex-end', margin: 8 },
  fab: { position: 'absolute', right: 16, bottom: 16 },
});
