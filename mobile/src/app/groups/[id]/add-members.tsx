import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ScrollView, StyleSheet } from 'react-native';
import { Button, HelperText, TextInput } from 'react-native-paper';

import { FormError } from '@/components/FormError';
import { Screen } from '@/components/Screen';
import { parseNames } from '@/features/groups/names';
import { groups, useInvalidateGroup } from '@/features/groups/queries';

export default function AddMembersScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const invalidate = useInvalidateGroup();
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const names = parseNames(text);

  async function submit() {
    setBusy(true);
    setError(null);
    try {
      await groups.addMembers(
        id,
        names.map((displayName) => ({ displayName })),
      );
      await invalidate(id);
      router.back();
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <TextInput
          label="Names, one per line"
          mode="outlined"
          multiline
          numberOfLines={8}
          value={text}
          onChangeText={setText}
          autoCapitalize="words"
        />
        <HelperText type="info">
          Add friends who haven&apos;t installed the app yet. Expenses can include them right away; they claim
          their name when they join with an invite.
        </HelperText>
        <FormError error={error} />
        <Button mode="contained" onPress={submit} loading={busy} disabled={busy || names.length === 0}>
          {names.length > 0 ? `Add ${names.length} ${names.length === 1 ? 'person' : 'people'}` : 'Add'}
        </Button>
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({ content: { padding: 16, gap: 8 } });
