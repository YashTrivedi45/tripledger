import { StyleSheet, View } from 'react-native';
import { Icon, Text } from 'react-native-paper';

import { spacing } from '@/theme';

interface Props {
  icon: string;
  title: string;
  message?: string;
  children?: React.ReactNode;
}

/** Friendly placeholder for screens with no data yet, with an optional call to action. */
export function EmptyState({ icon, title, message, children }: Props) {
  return (
    <View style={styles.container} accessibilityRole="summary">
      <Icon source={icon} size={56} />
      <Text variant="titleMedium" style={styles.title}>
        {title}
      </Text>
      {message ? (
        <Text variant="bodyMedium" style={styles.message}>
          {message}
        </Text>
      ) : null}
      {children}
    </View>
  );
}

const styles = StyleSheet.create({
  container: {
    flex: 1,
    alignItems: 'center',
    justifyContent: 'center',
    padding: spacing.xl,
    gap: spacing.sm,
  },
  title: { textAlign: 'center', marginTop: spacing.sm },
  message: { textAlign: 'center', opacity: 0.7 },
});
