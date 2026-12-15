import { router } from 'expo-router';
import { StyleSheet, View } from 'react-native';
import { Badge, List, Text } from 'react-native-paper';

import type { InboxEntry } from '@/api/chat';
import { formatMessageTime } from '@/lib/dates';
import { spacing } from '@/theme';

import { messagePreview } from './format';

export function InboxRow({ entry }: { entry: InboxEntry }) {
  const unread = entry.unreadCount;
  return (
    <List.Item
      title={entry.groupName}
      titleStyle={unread ? styles.unreadTitle : undefined}
      description={messagePreview(entry.lastMessage, entry.myMemberId) ?? 'No messages yet'}
      descriptionNumberOfLines={1}
      accessibilityLabel={`${entry.groupName}${unread ? `, ${unread} unread` : ''}`}
      onPress={() => router.push({ pathname: '/groups/[id]/chat', params: { id: entry.groupId } })}
      left={(props) => <List.Icon {...props} icon={entry.readOnly ? 'archive-outline' : 'account-group'} />}
      right={() => (
        <View style={styles.right}>
          <Text variant="labelSmall">{formatMessageTime(entry.activityAt)}</Text>
          {unread > 0 && <Badge>{unread > 99 ? '99+' : unread}</Badge>}
        </View>
      )}
    />
  );
}

const styles = StyleSheet.create({
  unreadTitle: { fontWeight: '700' },
  right: { alignItems: 'flex-end', justifyContent: 'center', gap: spacing.xs },
});
