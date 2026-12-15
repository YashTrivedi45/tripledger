import { memo, useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { Button, Dialog, Icon, Portal, Text, TextInput, useTheme } from 'react-native-paper';

import { type Extraction, isAmount, type ProposalEdits } from '@/api/assistant';
import type { Message } from '@/api/chat';
import { spacing } from '@/theme';

interface Props {
  message: Message;
  /** The extraction this card belongs to, when the card is still its latest one. */
  extraction?: Extraction;
  busy: boolean;
  onAnswer: (x: Extraction, value: string) => void;
  onConfirm: (x: Extraction, edits?: ProposalEdits) => void;
  onReject: (x: Extraction) => void;
}

/**
 * A card from the TripLedger assistant: a question with answer buttons, or a proposal to confirm, edit or reject.
 * The assistant only proposes; nothing is recorded until someone taps Confirm.
 */
export const AssistantCard = memo(function AssistantCard({
  message,
  extraction: x,
  busy,
  onAnswer,
  onConfirm,
  onReject,
}: Props) {
  const theme = useTheme();
  const [typed, setTyped] = useState('');
  const [editing, setEditing] = useState(false);
  const [amount, setAmount] = useState('');
  const [description, setDescription] = useState('');

  const asking = x?.status === 'ASKING' && x.question !== null && x.actions.answer;
  const proposing = x?.status === 'PROPOSED' && x.proposal !== null;
  const isExpense = x?.proposal?.kind === 'EXPENSE';

  function openEdit() {
    if (!x?.proposal) return;
    setAmount(x.proposal.amount);
    setDescription(x.proposal.description ?? '');
    setEditing(true);
  }

  function saveEdit() {
    if (!x?.proposal) return;
    const edits: ProposalEdits = {};
    if (amount.trim() !== x.proposal.amount) edits.amount = amount.trim();
    if (isExpense && description.trim() !== (x.proposal.description ?? ''))
      edits.description = description.trim();
    setEditing(false);
    onConfirm(x, edits);
  }

  const editValid = isAmount(amount) && (!isExpense || description.trim().length > 0);

  return (
    <View
      style={[styles.card, { backgroundColor: theme.colors.secondaryContainer }]}
      accessibilityLabel={`TripLedger assistant: ${message.text ?? ''}`}
    >
      <View style={styles.header}>
        <Icon source="robot-outline" size={16} color={theme.colors.onSecondaryContainer} />
        <Text variant="labelMedium" style={{ color: theme.colors.onSecondaryContainer }}>
          TripLedger assistant
        </Text>
      </View>
      <Text variant="bodyMedium" style={{ color: theme.colors.onSecondaryContainer }}>
        {message.text}
      </Text>

      {asking && x.question && (
        <View style={styles.actions}>
          {x.question.options.map((o) => (
            <Button
              key={o.value}
              mode={o.value === 'cancel' ? 'text' : 'outlined'}
              compact
              disabled={busy}
              onPress={() => onAnswer(x, o.value)}
            >
              {o.label}
            </Button>
          ))}
          {x.question.freeText && (
            <View style={styles.freeText}>
              <TextInput
                dense
                mode="outlined"
                style={styles.flex}
                value={typed}
                onChangeText={setTyped}
                placeholder="Type the amount"
                keyboardType="decimal-pad"
                accessibilityLabel="Your answer"
              />
              <Button
                mode="contained"
                compact
                disabled={busy || !isAmount(typed)}
                onPress={() => onAnswer(x, typed.trim())}
              >
                Send
              </Button>
            </View>
          )}
        </View>
      )}

      {proposing && (x.actions.confirm || x.actions.reject) && (
        <View style={styles.actions}>
          {x.actions.confirm && (
            <Button mode="contained" compact disabled={busy} onPress={() => onConfirm(x)}>
              Confirm
            </Button>
          )}
          {x.actions.confirm && (
            <Button mode="outlined" compact disabled={busy} onPress={openEdit}>
              Edit
            </Button>
          )}
          {x.actions.reject && (
            <Button mode="text" compact disabled={busy} onPress={() => onReject(x)}>
              Reject
            </Button>
          )}
        </View>
      )}

      {x?.status === 'ACCEPTED' && x.cardMessageId === message.id && (
        <Text variant="labelSmall" style={styles.status}>
          {x.result?.recorded === false ? 'Confirmed — waiting for the payer' : 'Recorded'}
        </Text>
      )}

      <Portal>
        <Dialog visible={editing} onDismiss={() => setEditing(false)}>
          <Dialog.Title>Edit before confirming</Dialog.Title>
          <Dialog.Content style={styles.dialog}>
            <TextInput
              mode="outlined"
              label="Amount"
              keyboardType="decimal-pad"
              value={amount}
              onChangeText={setAmount}
              error={amount.length > 0 && !isAmount(amount)}
            />
            {isExpense && (
              <TextInput
                mode="outlined"
                label="Description"
                value={description}
                maxLength={200}
                onChangeText={setDescription}
              />
            )}
            <Text variant="bodySmall">
              For other changes (payers, who shares it), reject this and use the expense form.
            </Text>
          </Dialog.Content>
          <Dialog.Actions>
            <Button onPress={() => setEditing(false)}>Cancel</Button>
            <Button disabled={!editValid} onPress={saveEdit}>
              Confirm
            </Button>
          </Dialog.Actions>
        </Dialog>
      </Portal>
    </View>
  );
});

const styles = StyleSheet.create({
  card: {
    alignSelf: 'stretch',
    marginVertical: spacing.sm,
    marginHorizontal: spacing.sm,
    padding: spacing.md,
    borderRadius: 14,
    gap: spacing.sm,
  },
  header: { flexDirection: 'row', alignItems: 'center', gap: 6 },
  actions: { flexDirection: 'row', flexWrap: 'wrap', gap: spacing.sm },
  freeText: { flexDirection: 'row', alignItems: 'center', gap: spacing.sm, width: '100%' },
  flex: { flex: 1 },
  status: { opacity: 0.7 },
  dialog: { gap: spacing.md },
});
