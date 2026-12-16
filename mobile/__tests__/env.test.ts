import { parseEnv } from '@/config/env';

describe('parseEnv', () => {
  it('accepts a URL and strips trailing slashes', () => {
    expect(parseEnv({ EXPO_PUBLIC_API_URL: 'http://192.168.1.10:8080/' })).toEqual({
      apiUrl: 'http://192.168.1.10:8080',
    });
  });

  it('fails clearly when the API URL is missing or invalid', () => {
    expect(() => parseEnv({})).toThrow(/EXPO_PUBLIC_API_URL/);
    expect(() => parseEnv({ EXPO_PUBLIC_API_URL: 'not a url' })).toThrow(/EXPO_PUBLIC_API_URL/);
  });

  it('requires https in release builds', () => {
    expect(() => parseEnv({ EXPO_PUBLIC_API_URL: 'http://api.example.com' }, { release: true })).toThrow(
      /https/,
    );
    expect(parseEnv({ EXPO_PUBLIC_API_URL: 'https://api.example.com/' }, { release: true })).toEqual({
      apiUrl: 'https://api.example.com',
    });
  });
});
