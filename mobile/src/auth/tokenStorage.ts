import * as SecureStore from 'expo-secure-store';

/**
 * Only the refresh token is persisted, in the platform keystore (Keychain / Android Keystore). The short-lived
 * access token lives in memory. Nothing else sensitive is ever stored on the device.
 */
const REFRESH_TOKEN_KEY = 'tripledger.refreshToken';

export const tokenStorage = {
  getRefreshToken: () => SecureStore.getItemAsync(REFRESH_TOKEN_KEY),
  setRefreshToken: (token: string) => SecureStore.setItemAsync(REFRESH_TOKEN_KEY, token),
  clear: () => SecureStore.deleteItemAsync(REFRESH_TOKEN_KEY),
};
export type TokenStorage = typeof tokenStorage;
