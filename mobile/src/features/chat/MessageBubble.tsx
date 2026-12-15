import { memo } from 'react';
import { Pressable, StyleSheet, View } from 'react-native';
import { Icon, Text, useTheme } from 'react-native-paper';

import type { Message } from '@/api/chat';
import { formatMessageTime } from '@/lib/dates';
import { spacing } from '@/theme';

import type { PendingMessage } from './model';

interface Props {
  message: Message;
  mine: boolean;
  senderName?: string;
  onLongPress?: (m: Message) => void;
}

export const MessageBubble = memo(function MessageBubble({
  message: m,
  mine,
  senderName,
  onLongPress,
}: Props) {
  const theme = useTheme();
  if (!m.senderMemberId) {
    // From TripLedger itself (someone joined, and later: transactions, payments).
    return (
      <View style={styles.system} accessibilityRole="text">
        <Text variant="labelMedium" style={styles.systemText}>
          {m.text}
        </Text>
      </View>
    );
  }
  const background = mine ? theme.colors.primaryContainer : theme.colors.surfaceVariant;
  const color = mine ? theme.colors.onPrimaryContainer : theme.colors.onSurfaceVariant;
  return (
    <Pressable
      onLongPress={() => onLongPress?.(m)}
      style={[styles.row, mine ? styles.mine : styles.theirs]}
      accessibilityHint={m.deleted ? undefined : 'Long press for options'}
    >
      <View style={[styles.bubble, { backgroundColor: background }]}>
        {!mine && senderName && (
          <Text variant="labelMedium" style={{ color: theme.colors.primary }}>
            {senderName}
          </Text>
        )}
        {m.deleted ? (
          <Text variant="bodyMedium" style={[styles.deleted, { color }]}>
            This message was deleted
          </Text>
        ) : (
          <Text variant="bodyMedium" style={{ color }} selectable>
            {m.text}
          </Text>
        )}
        <Text variant="labelSmall" style={[styles.meta, { color }]}>
          {m.edited ? 'edited · ' : ''}
          {formatMessageTime(m.createdAt)}
        </Text>
      </View>
    </Pressable>
  );
});

export function PendingBubble({
  pending: p,
  onPress,
}: {
  pending: PendingMessage;
  onPress: (p: PendingMessage) => void;
}) {
  const theme = useTheme();
  const icon = p.status === 'sending' ? 'clock-outline' : 'alert-circle-outline';
  const label = p.status === 'sending' ? 'Sending' : p.status === 'failed' ? 'Waiting to send' : 'Not sent';
  return (
    <Pressable
      onPress={() => onPress(p)}
      style={[styles.row, styles.mine]}
      accessibilityLabel={`${label}: ${p.text}`}
    >
      <View style={[styles.bubble, styles.pending, { backgroundColor: theme.colors.primaryContainer }]}>
        <Text variant="bodyMedium" style={{ color: theme.colors.onPrimaryContainer }}>
          {p.text}
        </Text>
        <View style={styles.pendingMeta}>
          <Icon source={icon} size={12} color={p.status === 'rejected' ? theme.colors.error : undefined} />
          <Text
            variant="labelSmall"
            style={p.status === 'rejected' ? { color: theme.colors.error } : undefined}
          >
            {label}
          </Text>
        </View>
      </View>
    </Pressable>
  );
}

const styles = StyleSheet.create({
  row: { marginVertical: 2, flexDirection: 'row' },
  mine: { justifyContent: 'flex-end' },
  theirs: { justifyContent: 'flex-start' },
  bubble: {
    maxWidth: '80%',
    borderRadius: 14,
    paddingHorizontal: spacing.md,
    paddingVertical: spacing.sm,
    gap: 2,
  },
  pending: { opacity: 0.75 },
  pendingMeta: { flexDirection: 'row', alignItems: 'center', gap: 4, alignSelf: 'flex-end' },
  meta: { alignSelf: 'flex-end', opacity: 0.7 },
  deleted: { fontStyle: 'italic', opacity: 0.7 },
  system: { alignItems: 'center', marginVertical: spacing.sm },
  systemText: { opacity: 0.7, textAlign: 'center' },
});
