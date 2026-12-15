import { MD3DarkTheme, MD3LightTheme, type MD3Theme } from 'react-native-paper';

/** Brand palette. Balance colours are always paired with text/sign, never used alone. */
const brand = {
  primary: '#0F766E', // teal: trust, money
  primaryDark: '#5EEAD4',
  positive: '#15803D',
  positiveDark: '#4ADE80',
  negative: '#B91C1C',
  negativeDark: '#F87171',
};

export type AppTheme = MD3Theme & { colors: MD3Theme['colors'] & { positive: string; negative: string } };

export const lightTheme: AppTheme = {
  ...MD3LightTheme,
  colors: {
    ...MD3LightTheme.colors,
    primary: brand.primary,
    positive: brand.positive,
    negative: brand.negative,
  },
};

export const darkTheme: AppTheme = {
  ...MD3DarkTheme,
  colors: {
    ...MD3DarkTheme.colors,
    primary: brand.primaryDark,
    positive: brand.positiveDark,
    negative: brand.negativeDark,
  },
};

export const spacing = { xs: 4, sm: 8, md: 16, lg: 24, xl: 32 } as const;
