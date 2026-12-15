import { router } from 'expo-router';
import { useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { Button, HelperText, Switch, Text, TextInput } from 'react-native-paper';

import { FormError } from '@/components/FormError';
import { Screen } from '@/components/Screen';
import { useCreateGroup } from '@/features/groups/queries';
import { parseIsoDate } from '@/lib/dates';
import { newIdempotencyKey } from '@/lib/ids';
import { parseAmountInput } from '@/lib/money';

export default function NewGroupScreen() {
  const [name, setName] = useState('');
  const [startDate, setStartDate] = useState('');
  const [endDate, setEndDate] = useState('');
  const [fundEnabled, setFundEnabled] = useState(true);
  const [target, setTarget] = useState('');
  // One key per form: a retry after a timeout cannot create the group twice.
  const idempotencyKey = useRef(newIdempotencyKey());
  const create = useCreateGroup();

  const start = parseIsoDate(startDate);
  const end = parseIsoDate(endDate);
  const amount = target.trim() ? parseAmountInput(target) : null;
  const invalid =
    !name.trim() || start === false || end === false || (fundEnabled && target.trim() !== '' && !amount);

  function submit() {
    create.mutate(
      {
        idempotencyKey: idempotencyKey.current,
        input: {
          name: name.trim(),
          startDate: start || undefined,
          endDate: end || undefined,
          currency: 'INR',
          fundEnabled,
          targetPerMember: fundEnabled && amount ? amount : undefined,
        },
      },
      {
        onSuccess: (group) => router.replace({ pathname: '/groups/[id]', params: { id: group.id } }),
      },
    );
  }

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <TextInput label="Group name" mode="outlined" value={name} onChangeText={setName} maxLength={80} />
        <View style={styles.row}>
          <TextInput
            style={styles.flex}
            label="Start (YYYY-MM-DD)"
            mode="outlined"
            value={startDate}
            onChangeText={setStartDate}
            keyboardType="numbers-and-punctuation"
            error={start === false}
          />
          <TextInput
            style={styles.flex}
            label="End (YYYY-MM-DD)"
            mode="outlined"
            value={endDate}
            onChangeText={setEndDate}
            keyboardType="numbers-and-punctuation"
            error={end === false}
          />
        </View>
        <View style={styles.switchRow}>
          <View style={styles.flex}>
            <Text variant="titleMedium">Common fund</Text>
            <Text variant="bodySmall">
              Everyone chips in to a pool you hold as admin; shared costs are paid from it.
            </Text>
          </View>
          <Switch value={fundEnabled} onValueChange={setFundEnabled} accessibilityLabel="Common fund" />
        </View>
        {fundEnabled && (
          <>
            <TextInput
              label="Suggested contribution per person (₹)"
              mode="outlined"
              value={target}
              onChangeText={setTarget}
              keyboardType="decimal-pad"
              error={target.trim() !== '' && !amount}
            />
            <HelperText type="info">Optional. Used to show who still needs to contribute.</HelperText>
          </>
        )}
        <FormError error={create.error} />
        <Button
          mode="contained"
          onPress={submit}
          loading={create.isPending}
          disabled={invalid || create.isPending}
        >
          Create group
        </Button>
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  row: { flexDirection: 'row', gap: 8 },
  flex: { flex: 1 },
  switchRow: { flexDirection: 'row', alignItems: 'center', gap: 12 },
});
