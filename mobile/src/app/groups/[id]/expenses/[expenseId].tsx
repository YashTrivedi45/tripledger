import { router, Stack, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { Button, Chip, Dialog, Divider, List, Portal, Text, TextInput } from 'react-native-paper';

import type { Expense } from '@/api/finance';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { CATEGORY_LABELS, payerLabel, STATUS_LABELS } from '@/features/finance/form';
import { useExpense, useExpenseAction } from '@/features/finance/queries';
import { ReceiptsSection } from '@/features/receipts/ReceiptsSection';
import { formatDate } from '@/lib/dates';
import { formatMoney } from '@/lib/money';

export default function ExpenseDetailScreen() {
  const { id, expenseId } = useLocalSearchParams<{ id: string; expenseId: string }>();
  const expense = useExpense(id, expenseId);
  if (!expense.data) {
    return (
      <Screen>
        <LoadingView error={expense.error} onRetry={() => void expense.refetch()} />
      </Screen>
    );
  }
  return <Detail groupId={id} expense={expense.data} />;
}

function Detail({ groupId, expense: e }: { groupId: string; expense: Expense }) {
  const action = useExpenseAction(groupId, e.id);
  const [asking, setAsking] = useState<'REJECT' | 'REVERSE' | null>(null);
  const [reason, setReason] = useState('');
  const can = (a: string) => e.actions.includes(a);

  function closeDialog() {
    setAsking(null);
    setReason('');
  }

  return (
    <Screen>
      <Stack.Screen options={{ title: e.description }} />
      <ScrollView contentContainerStyle={styles.content}>
        <Text variant="displaySmall">{formatMoney(e.amount, e.currency)}</Text>
        <View style={styles.chips}>
          <Chip compact icon={e.status === 'PROPOSED' ? 'clock-outline' : 'information-outline'}>
            {STATUS_LABELS[e.status] ?? e.status}
          </Chip>
          <Chip compact>{CATEGORY_LABELS[e.category as keyof typeof CATEGORY_LABELS] ?? e.category}</Chip>
          <Chip compact>{formatDate(e.expenseDate)}</Chip>
        </View>
        <Text variant="bodyLarge">Paid by {payerLabel(e.fundingSources)}</Text>
        {e.fundingSources.length > 1 &&
          e.fundingSources.map((s, i) => (
            <Text key={i} variant="bodyMedium">
              {s.type === 'FUND' ? 'Fund' : s.member?.displayName}: {formatMoney(s.amount, e.currency)}
            </Text>
          ))}
        {e.status === 'PROPOSED' && e.awaiting.length > 0 && (
          <Text variant="bodyMedium">
            Waiting for {e.awaiting.map((m) => m.displayName).join(' or ')} to confirm.
          </Text>
        )}
        {e.closeReason && <Text variant="bodyMedium">Reason: {e.closeReason}</Text>}
        {e.supersededByExpenseId && (
          <Button
            mode="text"
            onPress={() =>
              router.replace({
                pathname: '/groups/[id]/expenses/[expenseId]',
                params: { id: groupId, expenseId: e.supersededByExpenseId! },
              })
            }
          >
            See the corrected version
          </Button>
        )}
        {e.supersedesExpenseId && (
          <Button
            mode="text"
            onPress={() =>
              router.push({
                pathname: '/groups/[id]/expenses/[expenseId]',
                params: { id: groupId, expenseId: e.supersedesExpenseId! },
              })
            }
          >
            See the original
          </Button>
        )}

        <Divider />
        <List.Subheader>Split ({e.splitType.toLowerCase()})</List.Subheader>
        {e.splits.map((s) => (
          <List.Item
            key={s.member.id}
            title={s.member.displayName}
            right={() => <Text variant="bodyLarge">{formatMoney(s.amount, e.currency)}</Text>}
          />
        ))}
        <Divider />
        <ReceiptsSection groupId={groupId} expenseId={e.id} />
        <Divider />
        <Text variant="bodySmall">
          Added by {e.proposedBy?.displayName ?? 'someone'}
          {e.confirmedBy ? ` · confirmed by ${e.confirmedBy.displayName}` : ''}
          {e.closedBy ? ` · closed by ${e.closedBy.displayName}` : ''}
        </Text>

        <FormError error={action.error} />
        <View style={styles.actions}>
          {can('CONFIRM') && (
            <Button
              mode="contained"
              icon="check"
              loading={action.isPending}
              disabled={action.isPending}
              onPress={() => action.mutate({ action: 'CONFIRM' })}
            >
              Confirm
            </Button>
          )}
          {can('REJECT') && (
            <Button mode="outlined" disabled={action.isPending} onPress={() => setAsking('REJECT')}>
              Reject
            </Button>
          )}
          {can('CORRECT') && (
            <Button
              mode="outlined"
              icon="pencil"
              onPress={() =>
                router.push({ pathname: '/groups/[id]/expenses/new', params: { id: groupId, correct: e.id } })
              }
            >
              Correct
            </Button>
          )}
          {can('REVERSE') && (
            <Button
              mode="outlined"
              icon="undo"
              disabled={action.isPending}
              onPress={() => setAsking('REVERSE')}
            >
              Cancel expense
            </Button>
          )}
        </View>
      </ScrollView>

      <Portal>
        <Dialog visible={asking !== null} onDismiss={closeDialog}>
          <Dialog.Title>
            {asking === 'REVERSE' ? 'Cancel this expense?' : 'Reject this expense?'}
          </Dialog.Title>
          <Dialog.Content>
            <Text variant="bodyMedium">
              {asking === 'REVERSE'
                ? 'A reversing entry undoes its effect on balances. Both stay on record.'
                : 'It will not count in balances. The record stays.'}
            </Text>
            <TextInput
              label={asking === 'REVERSE' ? 'Reason (required)' : 'Reason (optional)'}
              mode="outlined"
              value={reason}
              onChangeText={setReason}
              maxLength={300}
            />
          </Dialog.Content>
          <Dialog.Actions>
            <Button onPress={closeDialog}>Back</Button>
            <Button
              disabled={asking === 'REVERSE' && !reason.trim()}
              onPress={() => {
                if (asking) action.mutate({ action: asking, reason: reason.trim() || undefined });
                closeDialog();
              }}
            >
              {asking === 'REVERSE' ? 'Cancel expense' : 'Reject'}
            </Button>
          </Dialog.Actions>
        </Dialog>
      </Portal>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 8 },
  chips: { flexDirection: 'row', gap: 6, flexWrap: 'wrap' },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: 8, marginTop: 8 },
});
