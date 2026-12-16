import Constants from 'expo-constants';
import * as Crypto from 'expo-crypto';
import * as Device from 'expo-device';
import * as Notifications from 'expo-notifications';
import * as SecureStore from 'expo-secure-store';
import { Platform } from 'react-native';

import type { notificationsApi } from '@/api/notifications';

const DEVICE_ID_KEY = 'tripledger.deviceId';

/** A random id for this install, kept on the phone: not a hardware identifier. */
export async function installId(): Promise<string> {
  const existing = await SecureStore.getItemAsync(DEVICE_ID_KEY);
  if (existing) return existing;
  const id = Crypto.randomUUID().replace(/-/g, '');
  await SecureStore.setItemAsync(DEVICE_ID_KEY, id);
  return id;
}

/** The EAS project id push tokens are issued for; without it (e.g. Expo Go without a project) push is skipped. */
export function easProjectId(): string | null {
  const extra = Constants.expoConfig?.extra as { eas?: { projectId?: string } } | undefined;
  return extra?.eas?.projectId ?? Constants.easConfig?.projectId ?? null;
}

export type PushSetup = { status: 'registered' } | { status: 'skipped'; reason: string };

/**
 * Asks permission (once) and registers this phone for push. Never throws: push is a convenience, the in-app
 * feed has everything.
 */
export async function registerForPush(api: ReturnType<typeof notificationsApi>): Promise<PushSetup> {
  try {
    if (Platform.OS === 'web') return { status: 'skipped', reason: 'web' };
    if (!Device.isDevice) return { status: 'skipped', reason: 'simulator' };
    const projectId = easProjectId();
    if (!projectId) return { status: 'skipped', reason: 'no-eas-project' };
    if (Platform.OS === 'android') {
      await Notifications.setNotificationChannelAsync('default', {
        name: 'Trip updates',
        // Re-exported through `export *`, which the lint resolver does not follow; TypeScript checks it.
        // eslint-disable-next-line import/namespace
        importance: Notifications.AndroidImportance.HIGH,
      });
    }
    let { status } = await Notifications.getPermissionsAsync();
    if (status !== 'granted') {
      status = (await Notifications.requestPermissionsAsync()).status;
    }
    if (status !== 'granted') return { status: 'skipped', reason: 'permission-denied' };
    const token = (await Notifications.getExpoPushTokenAsync({ projectId })).data;
    await api.registerDevice(await installId(), token, Platform.OS);
    return { status: 'registered' };
  } catch (e) {
    return { status: 'skipped', reason: e instanceof Error ? e.message : 'error' };
  }
}

export async function unregisterPush(api: ReturnType<typeof notificationsApi>): Promise<void> {
  const id = await SecureStore.getItemAsync(DEVICE_ID_KEY);
  if (id) await api.unregisterDevice(id);
}
