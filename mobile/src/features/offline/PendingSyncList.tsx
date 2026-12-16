import { StyleSheet, View } from 'react-native';
import { Button, Card, Text, useTheme } from 'react-native-paper';

import { formatMessageTime } from '@/lib/dates';

import { outbox, useOutboxItems, type OutboxItem } from './index';

/** "Waiting to sync" card for a group's queued expenses or contributions. Renders nothing when the queue is empty. */
export function PendingSyncList({ groupId, kind }: { groupId: string; kind: OutboxItem['kind'] }) {
  const items = useOutboxItems(groupId, kind);
  const theme = useTheme();
  if (items.length === 0) return null;
  return (
    <Card mode="outlined" style={styles.card}>
      <Card.Title
        title="Waiting to sync"
        subtitle="Saved on this phone. Sent automatically when you're back online."
        subtitleNumberOfLines={2}
      />
      <Card.Content style={styles.content}>
        {items.map((item) => (
          <View key={item.id} style={styles.row}>
            <View style={styles.text}>
              <Text variant="bodyMedium">{item.summary}</Text>
              <Text
                variant="bodySmall"
                style={{
                  color: item.status === 'failed' ? theme.colors.error : theme.colors.onSurfaceVariant,
                }}
              >
                {item.status === 'failed'
                  ? `Not recorded: ${item.error ?? 'refused by the server'}`
                  : `Pending sync · ${formatMessageTime(item.createdAt)}`}
              </Text>
            </View>
            {item.status === 'failed' ? (
              <>
                <Button compact onPress={() => void outbox.retry(item.id)}>
                  Retry
                </Button>
                <Button compact textColor={theme.colors.error} onPress={() => void outbox.discard(item.id)}>
                  Discard
                </Button>
              </>
            ) : (
              <Button compact onPress={() => void outbox.retry(item.id)}>
                Send now
              </Button>
            )}
          </View>
        ))}
      </Card.Content>
    </Card>
  );
}

const styles = StyleSheet.create({
  card: { margin: 16, marginBottom: 0 },
  content: { gap: 8 },
  row: { flexDirection: 'row', alignItems: 'center', gap: 4 },
  text: { flex: 1 },
});
