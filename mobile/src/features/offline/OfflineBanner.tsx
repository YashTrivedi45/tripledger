import { StyleSheet, View } from 'react-native';
import { Text, useTheme } from 'react-native-paper';

import { useIsOnline } from './network';

/** Thin strip at the top of every screen while the phone has no connection. */
export function OfflineBanner() {
  const online = useIsOnline();
  const theme = useTheme();
  if (online) return null;
  return (
    <View accessibilityRole="alert" style={[styles.banner, { backgroundColor: theme.colors.inverseSurface }]}>
      <Text variant="labelMedium" style={{ color: theme.colors.inverseOnSurface }}>
        Offline: showing saved data. New expenses will sync when you reconnect.
      </Text>
    </View>
  );
}

const styles = StyleSheet.create({
  banner: { paddingVertical: 6, paddingHorizontal: 16, alignItems: 'center' },
});
