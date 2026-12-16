import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useEffect } from 'react';

import { sessionManager } from '@/api';
import { useSession } from '@/auth/session';
import { LoadingView } from '@/components/LoadingView';
import { RealtimeBridge } from '@/features/chat/RealtimeBridge';
import { PushBridge } from '@/features/notifications/PushBridge';
import { OutboxBridge } from '@/features/offline/OutboxBridge';
import { AppProviders } from '@/providers/AppProviders';

export default function RootLayout() {
  return (
    <AppProviders>
      <StatusBar style="auto" />
      <RootStack />
    </AppProviders>
  );
}

function RootStack() {
  const status = useSession((s) => s.status);
  const userId = useSession((s) => s.user?.id);

  useEffect(() => {
    void sessionManager.restore();
  }, []);

  if (status === 'loading') return <LoadingView />;

  const signedIn = status === 'signedIn';
  return (
    <>
      {signedIn && userId && <RealtimeBridge userId={userId} />}
      {signedIn && userId && <PushBridge key={userId} />}
      {signedIn && userId && <OutboxBridge key={userId} userId={userId} />}
      <Stack screenOptions={{ headerBackButtonDisplayMode: 'minimal' }}>
        <Stack.Protected guard={!signedIn}>
          <Stack.Screen name="(auth)" options={{ headerShown: false }} />
        </Stack.Protected>
        <Stack.Protected guard={signedIn}>
          <Stack.Screen name="(tabs)" options={{ headerShown: false }} />
          <Stack.Screen name="groups/new" options={{ title: 'New group', presentation: 'modal' }} />
          <Stack.Screen name="groups/[id]/index" options={{ title: 'Group' }} />
          <Stack.Screen name="groups/[id]/invite" options={{ title: 'Invite people' }} />
          <Stack.Screen name="groups/[id]/add-members" options={{ title: 'Add members' }} />
          <Stack.Screen name="groups/[id]/chat" options={{ title: 'Chat' }} />
          <Stack.Screen name="groups/[id]/expenses/index" options={{ title: 'Expenses' }} />
          <Stack.Screen name="groups/[id]/expenses/new" options={{ title: 'Add expense' }} />
          <Stack.Screen name="groups/[id]/expenses/[expenseId]" options={{ title: 'Expense' }} />
          <Stack.Screen name="groups/[id]/fund" options={{ title: 'Common fund' }} />
          <Stack.Screen name="groups/[id]/balances" options={{ title: 'Balances' }} />
          <Stack.Screen name="groups/[id]/settle" options={{ title: 'Settle up' }} />
          <Stack.Screen name="groups/[id]/dashboard" options={{ title: 'Overview' }} />
          <Stack.Screen name="groups/[id]/export" options={{ title: 'Export to Excel' }} />
          <Stack.Screen name="groups/[id]/audit" options={{ title: 'Audit log' }} />
          <Stack.Screen name="join/index" options={{ title: 'Join a group' }} />
        </Stack.Protected>
        {/* Reachable from a deep link while signed out; it sends the user to sign in and back. */}
        <Stack.Screen name="join/[code]" options={{ title: 'Join group' }} />
      </Stack>
    </>
  );
}
