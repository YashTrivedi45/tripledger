import { FlashList } from '@shopify/flash-list';
import { RefreshControl } from 'react-native';

import { EmptyState } from '@/components/EmptyState';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { InboxRow } from '@/features/chat/InboxRow';
import { useInbox } from '@/features/chat/queries';

export default function ChatsScreen() {
  const inbox = useInbox();

  if (!inbox.data) {
    return (
      <Screen>
        <LoadingView error={inbox.error} onRetry={() => void inbox.refetch()} />
      </Screen>
    );
  }
  if (inbox.data.length === 0) {
    return (
      <Screen>
        <EmptyState
          icon="chat-outline"
          title="No conversations"
          message="Group chats show up here once you join a group."
        />
      </Screen>
    );
  }
  return (
    <Screen>
      <FlashList
        data={inbox.data}
        keyExtractor={(e) => e.groupId}
        renderItem={({ item }) => <InboxRow entry={item} />}
        refreshControl={
          <RefreshControl refreshing={inbox.isRefetching} onRefresh={() => void inbox.refetch()} />
        }
      />
    </Screen>
  );
}
