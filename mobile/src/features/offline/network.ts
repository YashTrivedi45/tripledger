import NetInfo from '@react-native-community/netinfo';
import { onlineManager } from '@tanstack/react-query';
import { useSyncExternalStore } from 'react';

let wired = false;

/**
 * Lets TanStack Query know when the phone goes offline and comes back: queries pause instead of failing, and
 * refetch on reconnect. Call once at startup.
 */
export function wireOnlineManager() {
  if (wired) return;
  wired = true;
  onlineManager.setEventListener((setOnline) =>
    NetInfo.addEventListener((state) => {
      // isInternetReachable is null while unknown: trust isConnected until the probe says otherwise.
      setOnline(!!state.isConnected && state.isInternetReachable !== false);
    }),
  );
}

export function useIsOnline(): boolean {
  return useSyncExternalStore(
    (cb) => onlineManager.subscribe(cb),
    () => onlineManager.isOnline(),
  );
}
