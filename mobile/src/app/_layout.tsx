import { Stack } from 'expo-router';
import { StatusBar } from 'expo-status-bar';
import { useEffect } from 'react';

import { sessionManager } from '@/api';
import { useSession } from '@/auth/session';
import { LoadingView } from '@/components/LoadingView';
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

  useEffect(() => {
    void sessionManager.restore();
  }, []);

  if (status === 'loading') return <LoadingView />;

  const signedIn = status === 'signedIn';
  return (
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
        <Stack.Screen name="join/index" options={{ title: 'Join a group' }} />
      </Stack.Protected>
      {/* Reachable from a deep link while signed out; it sends the user to sign in and back. */}
      <Stack.Screen name="join/[code]" options={{ title: 'Join group' }} />
    </Stack>
  );
}
