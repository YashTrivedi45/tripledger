/* eslint-disable @typescript-eslint/no-require-imports -- jest.mock factories must use require */
// Test-only configuration; real values come from mobile/.env at build time.
process.env.EXPO_PUBLIC_API_URL = 'http://api.test';

// Native modules without a JS fallback under Jest.
jest.mock('@react-native-community/netinfo', () =>
  require('@react-native-community/netinfo/jest/netinfo-mock.js'),
);
jest.mock('@react-native-async-storage/async-storage', () =>
  require('@react-native-async-storage/async-storage/jest/async-storage-mock'),
);
