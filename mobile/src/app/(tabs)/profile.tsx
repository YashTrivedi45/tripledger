import { EmptyState } from '@/components/EmptyState';
import { Screen } from '@/components/Screen';

export default function ProfileScreen() {
  return (
    <Screen>
      <EmptyState
        icon="account-circle-outline"
        title="Not signed in"
        message="Sign-in arrives in the next phase."
      />
    </Screen>
  );
}
