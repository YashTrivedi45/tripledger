import { StyleSheet } from 'react-native';
import { ActivityIndicator, Button, Card, Text } from 'react-native-paper';

import { ApiError } from '@/api/errors';
import { SUPPORTED_API_VERSION, useServerMeta } from '@/api/meta';
import { env } from '@/config/env';

/** Shows whether the app can reach a compatible API. Temporary until real home content lands (Phase 3+). */
export function ServerStatus() {
  const { data, error, isPending, refetch, isRefetching } = useServerMeta();

  let body: React.ReactNode;
  if (isPending) {
    body = <ActivityIndicator accessibilityLabel="Checking server" />;
  } else if (error) {
    body = <Text>{error instanceof ApiError ? error.userMessage : 'Could not reach the server.'}</Text>;
  } else if (data.apiVersion !== SUPPORTED_API_VERSION) {
    body = <Text>This app version is not compatible with the server. Please update the app.</Text>;
  } else {
    body = (
      <Text>
        Connected to {data.name} {data.version}
      </Text>
    );
  }

  return (
    <Card style={styles.card} mode="outlined">
      <Card.Title title="Server" subtitle={env.apiUrl} />
      <Card.Content>{body}</Card.Content>
      <Card.Actions>
        <Button onPress={() => refetch()} loading={isRefetching} disabled={isPending}>
          Retry
        </Button>
      </Card.Actions>
    </Card>
  );
}

const styles = StyleSheet.create({ card: { margin: 16 } });
