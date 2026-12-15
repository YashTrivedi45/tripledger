import { EmptyState } from '@/components/EmptyState';
import { Screen } from '@/components/Screen';

export default function ChatsScreen() {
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
