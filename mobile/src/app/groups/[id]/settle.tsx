import { Stack, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import { Button, Card, Chip, Dialog, List, Portal, Text, TextInput } from 'react-native-paper';

import type { Payment, Settlement, Step } from '@/api/settlement';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { useGroup } from '@/features/groups/queries';
import { describeStep, PAYMENT_STATUS, validPartialAmount } from '@/features/settlement/format';
import {
  usePaymentAction,
  usePayments,
  usePublishSettlement,
  useRecordPayment,
  useSettlement,
} from '@/features/settlement/queries';
import { newIdempotencyKey } from '@/lib/ids';
import { formatMoney } from '@/lib/money';

export default function SettleScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const group = useGroup(id);
  const plan = useSettlement(id);
  const payments = usePayments(id);

  if (!group.data || !plan.data) {
    return (
      <Screen>
        <LoadingView error={group.error ?? plan.error} onRetry={() => void plan.refetch()} />
      </Screen>
    );
  }
  const meId = group.data.me?.memberId;
  return (
    <Plan
      groupId={id}
      plan={plan.data}
      payments={payments.data ?? []}
      meId={meId}
      isAdmin={group.data.me?.role === 'ADMIN'}
      refreshing={plan.isRefetching}
      onRefresh={() => {
        void plan.refetch();
        void payments.refetch();
      }}
    />
  );
}

function Plan(props: {
  groupId: string;
  plan: Settlement;
  payments: Payment[];
  meId?: string;
  isAdmin: boolean;
  refreshing: boolean;
  onRefresh: () => void;
}) {
  const { groupId, plan, payments, meId, isAdmin } = props;
  const cur = plan.currency;
  const publish = usePublishSettlement(groupId);
  const action = usePaymentAction(groupId);
  const [paying, setPaying] = useState<Step | null>(null);
  const mySteps = plan.steps.filter((s) => s.mine);
  const otherSteps = plan.steps.filter((s) => !s.mine);
  const open = payments.filter((p) => p.status === 'CLAIMED');
  const done = payments.filter((p) => p.status !== 'CLAIMED');
  const myBalance = plan.balances.find((b) => b.member.id === meId);

  return (
    <Screen>
      <Stack.Screen options={{ title: 'Settle up' }} />
      <ScrollView
        contentContainerStyle={styles.content}
        refreshControl={<RefreshControl refreshing={props.refreshing} onRefresh={props.onRefresh} />}
      >
        {plan.complete ? (
          <Card>
            <Card.Title title="All settled" left={(p) => <List.Icon {...p} icon="check-decagram" />} />
            <Card.Content>
              <Text>Nobody owes anybody. Every balance is zero.</Text>
            </Card.Content>
          </Card>
        ) : (
          <Text variant="bodyMedium">
            The fewest payments that bring every balance to zero, worked out from the confirmed records.
            {plan.status === 'PUBLISHED' ? ' Shared with the group.' : ' Not yet shared by an admin.'}
          </Text>
        )}
        {myBalance && (
          <Text variant="titleMedium">
            Your balance: {formatMoney(myBalance.outstanding, cur, { signed: true })}
            {myBalance.outstanding !== myBalance.ledgerNet
              ? ' (after payments waiting for confirmation)'
              : ''}
          </Text>
        )}

        {mySteps.length > 0 && (
          <Card>
            <Card.Title title="For you" />
            {mySteps.map((s) => (
              <List.Item
                key={s.id}
                title={describeStep(s, cur, meId)}
                titleNumberOfLines={3}
                right={() => (
                  <Button mode="contained-tonal" compact onPress={() => setPaying(s)}>
                    {s.to.id === meId && s.carriedOutBy.id !== meId ? 'Received' : 'Record'}
                  </Button>
                )}
              />
            ))}
          </Card>
        )}

        {otherSteps.length > 0 && (
          <Card>
            <Card.Title title="Everyone else" />
            {otherSteps.map((s) => (
              <List.Item
                key={s.id}
                title={describeStep(s, cur, meId)}
                titleNumberOfLines={3}
                right={() =>
                  isAdmin ? (
                    <Button compact onPress={() => setPaying(s)}>
                      Record
                    </Button>
                  ) : null
                }
              />
            ))}
          </Card>
        )}

        {open.length > 0 && (
          <Card>
            <Card.Title title="Waiting for confirmation" />
            {open.map((p) => (
              <PaymentRow
                key={p.id}
                p={p}
                cur={cur}
                meId={meId}
                busy={action.isPending}
                onAct={action.mutate}
              />
            ))}
          </Card>
        )}
        <FormError error={action.error} />

        {!plan.complete && (
          <Card>
            <Card.Title title="Totals" />
            <Card.Content>
              <Text>To receive: {formatMoney(plan.totals.receivable, cur)}</Text>
              <Text>To pay: {formatMoney(plan.totals.payable, cur)}</Text>
              <Text>Fund: {formatMoney(plan.fundBalance, cur)}</Text>
            </Card.Content>
          </Card>
        )}

        {isAdmin && plan.status === 'PROVISIONAL' && (
          <Button mode="contained" loading={publish.isPending} onPress={() => publish.mutate(plan.id)}>
            Share the plan with the group
          </Button>
        )}
        <FormError error={publish.error} />

        {done.length > 0 && (
          <Card>
            <Card.Title title="History" />
            {done.map((p) => (
              <PaymentRow key={p.id} p={p} cur={cur} meId={meId} busy={false} onAct={() => undefined} />
            ))}
          </Card>
        )}
        <Text variant="bodySmall" style={styles.muted}>
          Plan version {plan.planVersion} · ledger entry {plan.basedOnLedgerSeq}. A payment counts once the
          person who received it (or an admin) confirms.
        </Text>
      </ScrollView>
      {paying && (
        <RecordDialog
          groupId={groupId}
          plan={plan}
          step={paying}
          meId={meId}
          onClose={() => setPaying(null)}
        />
      )}
    </Screen>
  );
}

function PaymentRow(props: {
  p: Payment;
  cur: string;
  meId?: string;
  busy: boolean;
  onAct: (v: { id: string; action: 'confirm' | 'cancel' }) => void;
}) {
  const { p, cur } = props;
  const who = p.from ? `${p.from.displayName} → ${p.to.displayName}` : `Fund → ${p.to.displayName}`;
  return (
    <List.Item
      title={`${who} · ${formatMoney(p.amount, cur)}`}
      description={`${PAYMENT_STATUS[p.status]} · recorded by ${p.recordedBy.displayName}`}
      right={() => (
        <View style={styles.row}>
          {p.canConfirm && (
            <Button
              compact
              disabled={props.busy}
              onPress={() => props.onAct({ id: p.id, action: 'confirm' })}
            >
              Confirm
            </Button>
          )}
          {p.canCancel && (
            <Button compact disabled={props.busy} onPress={() => props.onAct({ id: p.id, action: 'cancel' })}>
              Withdraw
            </Button>
          )}
          {p.status !== 'CLAIMED' && <Chip compact>{PAYMENT_STATUS[p.status]}</Chip>}
        </View>
      )}
    />
  );
}

function RecordDialog(props: {
  groupId: string;
  plan: Settlement;
  step: Step;
  meId?: string;
  onClose: () => void;
}) {
  const { step, plan } = props;
  const record = useRecordPayment(props.groupId);
  const [amount, setAmount] = useState(step.amount);
  // One key per dialog: a retry after a network error cannot record the payment twice.
  const [key] = useState(newIdempotencyKey);
  const valid = validPartialAmount(amount, step.amount);
  const receiving = step.to.id === props.meId;

  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>Record payment</Dialog.Title>
        <Dialog.Content style={styles.dialog}>
          <Text>{describeStep(step, plan.currency, props.meId)}</Text>
          <TextInput
            mode="outlined"
            label="Amount paid"
            keyboardType="decimal-pad"
            value={amount}
            onChangeText={setAmount}
            error={amount !== '' && valid === null}
          />
          <Text variant="bodySmall">
            {receiving
              ? 'You received it, so it counts at once.'
              : `Part payments are fine. It counts once ${step.to.displayName} confirms receiving it.`}
          </Text>
          <FormError error={record.error} />
        </Dialog.Content>
        <Dialog.Actions>
          <Button onPress={props.onClose}>Cancel</Button>
          <Button
            disabled={valid === null || record.isPending}
            loading={record.isPending}
            onPress={() =>
              record.mutate(
                { input: { settlementId: plan.id, stepId: step.id, amount: valid! }, key },
                { onSuccess: props.onClose },
              )
            }
          >
            Record
          </Button>
        </Dialog.Actions>
      </Dialog>
    </Portal>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  row: { flexDirection: 'row', alignItems: 'center' },
  dialog: { gap: 8 },
  muted: { opacity: 0.7 },
});
