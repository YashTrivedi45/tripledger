import * as Clipboard from 'expo-clipboard';
import { Stack, useLocalSearchParams } from 'expo-router';
import { useEffect, useRef } from 'react';
import { Share, StyleSheet, View } from 'react-native';
import { Button, Card, Text } from 'react-native-paper';

import { useMutation } from '@tanstack/react-query';

import type { Invitation } from '@/api/schemas';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { groups, useGroup } from '@/features/groups/queries';
import { formatDate } from '@/lib/dates';

/**
 * Creates an invite when opened: a group invite (default 50 uses, 14 days), or a single-use personal invite when
 * opened for a placeholder member, which lets that person claim their existing name and records.
 */
export default function InviteScreen() {
  const { id, memberId, name } = useLocalSearchParams<{ id: string; memberId?: string; name?: string }>();
  const group = useGroup(id);
  const create = useMutation({
    mutationFn: () => groups.createInvitation(id, memberId ? { placeholderMemberId: memberId } : {}),
  });
  const started = useRef(false);

  useEffect(() => {
    if (!started.current) {
      started.current = true;
      create.mutate();
    }
  }, [create]);

  const title = name ? `Invite ${name}` : 'Invite people';
  if (!create.data) {
    return (
      <Screen>
        <Stack.Screen options={{ title }} />
        <LoadingView error={create.error} onRetry={() => create.mutate()} />
      </Screen>
    );
  }
  return (
    <Screen>
      <Stack.Screen options={{ title }} />
      <InviteCard invitation={create.data} groupName={group.data?.name ?? 'our group'} personFor={name} />
    </Screen>
  );
}

function InviteCard({
  invitation,
  groupName,
  personFor,
}: {
  invitation: Invitation;
  groupName: string;
  personFor?: string;
}) {
  const message =
    `Join "${groupName}" on TripLedger: ${invitation.link}\n` +
    `Or enter code ${invitation.displayCode} in the app.`;
  return (
    <View style={styles.content}>
      <Card mode="outlined">
        <Card.Content style={styles.card}>
          <Text variant="labelLarge">Invite code</Text>
          <Text
            variant="displaySmall"
            selectable
            accessibilityLabel={`Invite code ${invitation.displayCode}`}
          >
            {invitation.displayCode}
          </Text>
          <Text variant="bodySmall">
            {personFor ? `Only for ${personFor}, once. ` : `Up to ${invitation.maxUses} people. `}
            Expires {formatDate(invitation.expiresAt.slice(0, 10))}.
          </Text>
        </Card.Content>
      </Card>
      <Button mode="contained" icon="share-variant" onPress={() => void Share.share({ message })}>
        Share invite
      </Button>
      <Button icon="content-copy" onPress={() => void Clipboard.setStringAsync(invitation.displayCode)}>
        Copy code
      </Button>
    </View>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  card: { alignItems: 'center', gap: 8 },
});
