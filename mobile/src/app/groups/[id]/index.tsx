import { router, Stack, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { Alert, RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import { Button, Chip, Divider, List, Menu, Text } from 'react-native-paper';

import { ApiError } from '@/api/errors';
import type { Group, Member } from '@/api/schemas';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { groups, useGroup, useInvalidateGroup, useMembers } from '@/features/groups/queries';
import { formatDateRange } from '@/lib/dates';
import { formatMoney } from '@/lib/money';

export default function GroupDetailScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const group = useGroup(id);
  const members = useMembers(id);
  const invalidate = useInvalidateGroup();

  if (!group.data || !members.data) {
    return (
      <Screen>
        <LoadingView error={group.error ?? members.error} onRetry={() => void invalidate(id)} />
      </Screen>
    );
  }

  const g = group.data;
  const isAdmin = g.me?.role === 'ADMIN';
  const refreshing = group.isRefetching || members.isRefetching;

  return (
    <Screen>
      <Stack.Screen options={{ title: g.name }} />
      <ScrollView
        refreshControl={<RefreshControl refreshing={refreshing} onRefresh={() => void invalidate(id)} />}
        contentContainerStyle={styles.content}
      >
        <GroupHeader group={g} />
        <Button
          mode="contained"
          icon="view-dashboard-outline"
          onPress={() => router.push({ pathname: '/groups/[id]/dashboard', params: { id } })}
        >
          Trip overview
        </Button>
        <View style={styles.actions}>
          <Button
            mode="contained-tonal"
            icon="chat"
            onPress={() => router.push({ pathname: '/groups/[id]/chat', params: { id } })}
          >
            Open chat
          </Button>
          <Button
            mode="contained-tonal"
            icon="receipt"
            onPress={() => router.push({ pathname: '/groups/[id]/expenses', params: { id } })}
          >
            Expenses
          </Button>
        </View>
        <View style={styles.actions}>
          {g.fund.enabled && (
            <Button
              mode="outlined"
              icon="piggy-bank"
              onPress={() => router.push({ pathname: '/groups/[id]/fund', params: { id } })}
            >
              Fund
            </Button>
          )}
          <Button
            mode="outlined"
            icon="scale-balance"
            onPress={() => router.push({ pathname: '/groups/[id]/balances', params: { id } })}
          >
            Balances
          </Button>
          <Button
            mode="outlined"
            icon="handshake-outline"
            onPress={() => router.push({ pathname: '/groups/[id]/settle', params: { id } })}
          >
            Settle up
          </Button>
        </View>
        {isAdmin && (
          <View style={styles.actions}>
            <Button
              mode="contained"
              icon="account-plus"
              onPress={() => router.push({ pathname: '/groups/[id]/invite', params: { id } })}
            >
              Invite
            </Button>
            <Button
              mode="outlined"
              icon="account-multiple-plus"
              onPress={() => router.push({ pathname: '/groups/[id]/add-members', params: { id } })}
            >
              Add names
            </Button>
          </View>
        )}
        <Divider />
        <List.Subheader>Members ({members.data.length})</List.Subheader>
        {members.data.map((m) => (
          <MemberRow key={m.id} group={g} member={m} onChanged={() => void invalidate(id)} />
        ))}
      </ScrollView>
    </Screen>
  );
}

function GroupHeader({ group }: { group: Group }) {
  const dates = formatDateRange(group.startDate, group.endDate);
  return (
    <View style={styles.header}>
      {dates && <Text variant="bodyMedium">{dates}</Text>}
      {group.description && <Text variant="bodyMedium">{group.description}</Text>}
      <View style={styles.chips}>
        {group.status !== 'ACTIVE' && <Chip compact>{group.status.toLowerCase()}</Chip>}
        {group.fund.enabled && (
          <Chip compact icon="piggy-bank">
            {group.fund.targetPerMember
              ? `Fund: ${formatMoney(group.fund.targetPerMember, group.currency)} each`
              : 'Common fund'}
          </Chip>
        )}
        {group.me?.isCustodian && (
          <Chip compact icon="shield-account">
            You hold the fund
          </Chip>
        )}
      </View>
    </View>
  );
}

function MemberRow({ group, member, onChanged }: { group: Group; member: Member; onChanged: () => void }) {
  const [menuOpen, setMenuOpen] = useState(false);
  const isMe = group.me?.memberId === member.id;
  const isAdmin = group.me?.role === 'ADMIN';
  const canManage = isAdmin || isMe;

  const tags = [
    member.role === 'ADMIN' ? 'Admin' : null,
    member.isCustodian ? 'Holds the fund' : null,
    member.isPlaceholder ? 'Not joined yet' : null,
    isMe ? 'You' : null,
  ].filter(Boolean);

  async function run(action: () => Promise<unknown>) {
    setMenuOpen(false);
    try {
      await action();
      onChanged();
    } catch (e) {
      Alert.alert('Could not update', e instanceof ApiError ? e.userMessage : 'Please try again.');
    }
  }

  function confirmRemove() {
    setMenuOpen(false);
    Alert.alert(
      isMe ? 'Leave group?' : `Remove ${member.displayName}?`,
      isMe
        ? 'You will lose access to this group. Your records stay in it.'
        : 'Their records stay in the group. They can be added back later.',
      [
        { text: 'Cancel', style: 'cancel' },
        {
          text: isMe ? 'Leave' : 'Remove',
          style: 'destructive',
          onPress: () =>
            void run(async () => {
              await groups.removeMember(group.id, member.id);
              if (isMe) router.back();
            }),
        },
      ],
    );
  }

  return (
    <List.Item
      title={member.displayName}
      description={[...tags, member.aliases.length ? `aka ${member.aliases.join(', ')}` : null]
        .filter(Boolean)
        .join(' · ')}
      left={(props) => (
        <List.Icon {...props} icon={member.isPlaceholder ? 'account-clock-outline' : 'account'} />
      )}
      right={() =>
        canManage ? (
          <Menu
            visible={menuOpen}
            onDismiss={() => setMenuOpen(false)}
            anchor={
              <Button
                compact
                onPress={() => setMenuOpen(true)}
                accessibilityLabel={`Options for ${member.displayName}`}
              >
                •••
              </Button>
            }
          >
            {isAdmin && !member.isPlaceholder && member.role === 'MEMBER' && (
              <Menu.Item
                title="Make admin"
                onPress={() =>
                  void run(() =>
                    groups.updateMember(group.id, member.id, { role: 'ADMIN', version: member.version }),
                  )
                }
              />
            )}
            {isAdmin && member.role === 'ADMIN' && !member.isCustodian && (
              <Menu.Item
                title="Remove as admin"
                onPress={() =>
                  void run(() =>
                    groups.updateMember(group.id, member.id, { role: 'MEMBER', version: member.version }),
                  )
                }
              />
            )}
            {isAdmin && member.isPlaceholder && (
              <Menu.Item
                title="Send personal invite"
                onPress={() => {
                  setMenuOpen(false);
                  router.push({
                    pathname: '/groups/[id]/invite',
                    params: { id: group.id, memberId: member.id, name: member.displayName },
                  });
                }}
              />
            )}
            <Menu.Item title={isMe ? 'Leave group' : 'Remove from group'} onPress={confirmRemove} />
          </Menu>
        ) : null
      }
    />
  );
}

const styles = StyleSheet.create({
  content: { paddingBottom: 32 },
  header: { padding: 16, gap: 8 },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 8 },
  actions: { flexDirection: 'row', gap: 8, paddingHorizontal: 16, paddingBottom: 16 },
});
