import { EmptyState } from '@/components/EmptyState';
import { Screen } from '@/components/Screen';

export default function GroupsScreen() {
  return (
    <Screen>
      <EmptyState
        icon="account-group"
        title="No groups yet"
        message="Create a trip group or join one with an invite code."
      />
    </Screen>
  );
}
