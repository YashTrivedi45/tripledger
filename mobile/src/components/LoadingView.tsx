import { StyleSheet, View } from 'react-native';
import { ActivityIndicator, Button, Text } from 'react-native-paper';

import { ApiError } from '@/api/errors';

/** Loading spinner, or an error with a retry button. */
export function LoadingView({ error, onRetry }: { error?: unknown; onRetry?: () => void }) {
  return (
    <View style={styles.root}>
      {error ? (
        <>
          <Text variant="bodyLarge" style={styles.text}>
            {error instanceof ApiError ? error.userMessage : 'Something went wrong.'}
          </Text>
          {onRetry && <Button onPress={onRetry}>Try again</Button>}
        </>
      ) : (
        <ActivityIndicator accessibilityLabel="Loading" />
      )}
    </View>
  );
}

const styles = StyleSheet.create({
  root: { flex: 1, alignItems: 'center', justifyContent: 'center', padding: 24, gap: 12 },
  text: { textAlign: 'center' },
});
