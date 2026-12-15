import { ScrollView } from 'react-native';

import { EmptyState } from '@/components/EmptyState';
import { Screen } from '@/components/Screen';
import { ServerStatus } from '@/components/ServerStatus';

export default function HomeScreen() {
  return (
    <Screen>
      <ScrollView contentContainerStyle={{ flexGrow: 1 }}>
        <ServerStatus />
        <EmptyState
          icon="airplane"
          title="Your trips will appear here"
          message="Balances, pending confirmations and recent activity, once you join a group."
        />
      </ScrollView>
    </Screen>
  );
}
