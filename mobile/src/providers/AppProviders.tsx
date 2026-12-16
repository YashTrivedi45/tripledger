import AsyncStorage from '@react-native-async-storage/async-storage';
import { createAsyncStoragePersister } from '@tanstack/query-async-storage-persister';
import { type Query, QueryClient } from '@tanstack/react-query';
import { PersistQueryClientProvider } from '@tanstack/react-query-persist-client';
import Constants from 'expo-constants';
import { type ReactNode, useEffect, useState } from 'react';
import { useColorScheme } from 'react-native';
import { PaperProvider } from 'react-native-paper';
import { SafeAreaProvider } from 'react-native-safe-area-context';

import { ApiError } from '@/api/errors';
import { useSession } from '@/auth/session';
import { wireOnlineManager } from '@/features/offline/network';
import { darkTheme, lightTheme } from '@/theme';

/** How long saved screens stay usable offline. */
const CACHE_MAX_AGE_MS = 7 * 24 * 60 * 60 * 1000;

/**
 * Queries not kept on the phone: previews are throwaway; UPI links, receipt views and exports are short-lived
 * signed URLs; invite codes let people join; the audit log is admin-only and long.
 */
const NOT_PERSISTED = new Set(['preview', 'upi-link', 'view', 'exports', 'invitations', 'audit-log']);

export function shouldPersistQuery(query: Pick<Query, 'queryKey' | 'state'>): boolean {
  if (query.state.status !== 'success') return false;
  return !query.queryKey.some((part) => typeof part === 'string' && NOT_PERSISTED.has(part));
}

function makeQueryClient() {
  return new QueryClient({
    defaultOptions: {
      queries: {
        // Don't hammer the API on client errors (4xx); retry transient failures once.
        retry: (failureCount, error) =>
          !(error instanceof ApiError && error.status !== undefined && error.status < 500) &&
          failureCount < 1,
        staleTime: 30_000,
        // Kept at least as long as the saved copy, or the restored data would be thrown away straight away.
        gcTime: CACHE_MAX_AGE_MS,
      },
      mutations: { retry: false },
    },
  });
}

const persister = createAsyncStoragePersister({
  storage: AsyncStorage,
  key: 'tripledger.query-cache',
  throttleTime: 2_000,
});

export function AppProviders({ children }: { children: ReactNode }) {
  const scheme = useColorScheme();
  const [queryClient] = useState(() => {
    wireOnlineManager();
    return makeQueryClient();
  });

  // Signing out (or deleting the account) leaves nothing of that user's groups or money on the phone.
  useEffect(
    () =>
      useSession.subscribe((s, prev) => {
        if (s.status === 'signedOut' && prev.status !== 'signedOut') {
          queryClient.clear();
          void persister.removeClient();
        }
      }),
    [queryClient],
  );

  return (
    <SafeAreaProvider>
      <PersistQueryClientProvider
        client={queryClient}
        persistOptions={{
          persister,
          maxAge: CACHE_MAX_AGE_MS,
          // A new app version may read data differently: start from a fresh cache.
          buster: Constants.expoConfig?.version ?? 'dev',
          dehydrateOptions: { shouldDehydrateQuery: shouldPersistQuery },
        }}
      >
        <PaperProvider theme={scheme === 'dark' ? darkTheme : lightTheme}>{children}</PaperProvider>
      </PersistQueryClientProvider>
    </SafeAreaProvider>
  );
}
