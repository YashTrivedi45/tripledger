import * as SecureStore from 'expo-secure-store';

/**
 * Only the refresh token is persisted, in the platform keystore (Keychain / Android Keystore). The short-lived
 * access token lives in memory. Next to it sits the signed-in user's own profile (name, email, phone, UPI ID), so
 * the app can open offline; it is removed on sign-out. Nothing else sensitive is ever stored on the device.
 */
const REFRESH_TOKEN_KEY = 'tripledger.refreshToken';
const USER_KEY = 'tripledger.user';

export interface TokenStorage {
  getRefreshToken(): Promise<string | null>;
  setRefreshToken(token: string): Promise<void>;
  getUser?(): Promise<string | null>;
  setUser?(json: string): Promise<void>;
  clear(): Promise<void>;
}

export const tokenStorage: TokenStorage = {
  getRefreshToken: () => SecureStore.getItemAsync(REFRESH_TOKEN_KEY),
  setRefreshToken: (token) => SecureStore.setItemAsync(REFRESH_TOKEN_KEY, token),
  getUser: () => SecureStore.getItemAsync(USER_KEY),
  setUser: (json) => SecureStore.setItemAsync(USER_KEY, json),
  clear: async () => {
    await SecureStore.deleteItemAsync(REFRESH_TOKEN_KEY);
    await SecureStore.deleteItemAsync(USER_KEY);
  },
};
