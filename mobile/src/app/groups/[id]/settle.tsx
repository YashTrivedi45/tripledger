import { Stack, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { Image, Linking, RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import {
  Button,
  Card,
  Chip,
  Dialog,
  HelperText,
  List,
  Portal,
  SegmentedButtons,
  Text,
  TextInput,
} from 'react-native-paper';

import type { Payment, PaymentMethod, Settlement, Step } from '@/api/settlement';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { useGroup } from '@/features/groups/queries';
import { useSendReminders } from '@/features/notifications/queries';
import {
  describeStep,
  isOpenPayment,
  normalizeUtr,
  normalizeVpa,
  PAYMENT_METHOD,
  PAYMENT_STATUS,
  validPartialAmount,
} from '@/features/settlement/format';
import {
  type PaymentAction,
  usePaymentAction,
  usePayments,
  usePublishSettlement,
  useRecordPayment,
  useSetUpiId,
  useSettlement,
  useStartUpi,
  useUpiId,
  useUpiLink,
} from '@/features/settlement/queries';
import { newIdempotencyKey } from '@/lib/ids';
import { formatMoney } from '@/lib/money';

type MemberRef = Step['to'];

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

type Dialogs =
  | { kind: 'record'; step: Step }
  | { kind: 'startUpi'; step: Step }
  | { kind: 'upi'; paymentId: string }
  | { kind: 'claim'; payment: Payment }
  | { kind: 'dispute'; payment: Payment }
  | { kind: 'upiId'; member: MemberRef }
  | null;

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
  const remind = useSendReminders(groupId);
  const [dialog, setDialog] = useState<Dialogs>(null);
  const mySteps = plan.steps.filter((s) => s.mine);
  const otherSteps = plan.steps.filter((s) => !s.mine);
  const open = payments.filter(isOpenPayment);
  const done = payments.filter((p) => !isOpenPayment(p));
  const myBalance = plan.balances.find((b) => b.member.id === meId);
  // People who receive money in this plan, and me: where they get paid.
  const receivers = uniqueMembers([
    ...plan.steps.filter((s) => s.kind !== 'RETAIN').map((s) => s.to),
    ...plan.balances.filter((b) => b.member.id === meId).map((b) => b.member),
  ]);

  const onAct = (a: PaymentAction | { id: string; action: 'payUpi' | 'claimDialog' | 'disputeDialog' }) => {
    const p = payments.find((x) => x.id === a.id);
    if (a.action === 'payUpi') setDialog({ kind: 'upi', paymentId: a.id });
    else if (a.action === 'claimDialog' && p) setDialog({ kind: 'claim', payment: p });
    else if (a.action === 'disputeDialog' && p) setDialog({ kind: 'dispute', payment: p });
    else action.mutate(a as PaymentAction);
  };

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
            {myBalance.outstanding !== myBalance.ledgerNet ? ' (after payments in progress)' : ''}
          </Text>
        )}

        {mySteps.length > 0 && (
          <Card>
            <Card.Title title="For you" />
            {mySteps.map((s) => {
              const iPay = s.carriedOutBy.id === meId && s.kind !== 'RETAIN';
              return (
                <List.Item
                  key={s.id}
                  title={describeStep(s, cur, meId)}
                  titleNumberOfLines={3}
                  description={() =>
                    iPay ? (
                      <View style={styles.row}>
                        <Button
                          mode="contained"
                          compact
                          icon="qrcode"
                          onPress={() => setDialog({ kind: 'startUpi', step: s })}
                        >
                          Pay by UPI
                        </Button>
                        <Button compact onPress={() => setDialog({ kind: 'record', step: s })}>
                          Paid another way
                        </Button>
                      </View>
                    ) : (
                      <View style={styles.row}>
                        <Button
                          mode="contained-tonal"
                          compact
                          onPress={() => setDialog({ kind: 'record', step: s })}
                        >
                          {s.to.id === meId && s.carriedOutBy.id !== meId ? 'Received' : 'Record'}
                        </Button>
                      </View>
                    )
                  }
                />
              );
            })}
          </Card>
        )}

        {open.length > 0 && (
          <Card>
            <Card.Title title="In progress" />
            {open.map((p) => (
              <PaymentRow key={p.id} p={p} cur={cur} busy={action.isPending} onAct={onAct} />
            ))}
          </Card>
        )}
        <FormError error={action.error} />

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
                    <Button compact onPress={() => setDialog({ kind: 'record', step: s })}>
                      Record
                    </Button>
                  ) : null
                }
              />
            ))}
          </Card>
        )}

        {!plan.complete && receivers.length > 0 && (
          <Card>
            <Card.Title title="Where to pay" subtitle="UPI IDs used for payment links" />
            {receivers.map((m) => (
              <UpiIdRow
                key={m.id}
                groupId={groupId}
                member={m}
                editable={isAdmin || m.id === meId}
                isMe={m.id === meId}
                onEdit={() => setDialog({ kind: 'upiId', member: m })}
              />
            ))}
          </Card>
        )}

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
        {isAdmin && plan.status === 'PUBLISHED' && !plan.complete && (
          <Button
            icon="bell-ring-outline"
            loading={remind.isPending}
            disabled={remind.isPending || remind.isSuccess}
            onPress={() => remind.mutate()}
          >
            {remind.data
              ? `Reminded ${remind.data.notified} ${remind.data.notified === 1 ? 'person' : 'people'}`
              : 'Remind everyone who still has to pay or confirm'}
          </Button>
        )}
        <FormError error={remind.error} />

        {done.length > 0 && (
          <Card>
            <Card.Title title="History" />
            {done.map((p) => (
              <PaymentRow key={p.id} p={p} cur={cur} busy={false} onAct={() => undefined} />
            ))}
          </Card>
        )}
        <Text variant="bodySmall" style={styles.muted}>
          Plan version {plan.planVersion} · ledger entry {plan.basedOnLedgerSeq}. TripLedger cannot see bank
          accounts: a payment counts once the person who received it (or an admin) confirms.
        </Text>
      </ScrollView>

      {dialog?.kind === 'record' && (
        <RecordDialog
          groupId={groupId}
          plan={plan}
          step={dialog.step}
          meId={meId}
          onClose={() => setDialog(null)}
        />
      )}
      {dialog?.kind === 'startUpi' && (
        <StartUpiDialog
          groupId={groupId}
          plan={plan}
          step={dialog.step}
          meId={meId}
          onClose={() => setDialog(null)}
          onStarted={(paymentId) => setDialog({ kind: 'upi', paymentId })}
        />
      )}
      {dialog?.kind === 'upi' && (
        <UpiDialog groupId={groupId} paymentId={dialog.paymentId} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'claim' && (
        <ClaimDialog groupId={groupId} payment={dialog.payment} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'dispute' && (
        <DisputeDialog groupId={groupId} payment={dialog.payment} onClose={() => setDialog(null)} />
      )}
      {dialog?.kind === 'upiId' && (
        <UpiIdDialog
          groupId={groupId}
          member={dialog.member}
          isMe={dialog.member.id === meId}
          onClose={() => setDialog(null)}
        />
      )}
    </Screen>
  );
}

function uniqueMembers(list: MemberRef[]): MemberRef[] {
  const seen = new Map<string, MemberRef>();
  for (const m of list) if (!seen.has(m.id)) seen.set(m.id, m);
  return [...seen.values()];
}

function PaymentRow(props: {
  p: Payment;
  cur: string;
  busy: boolean;
  onAct: (a: PaymentAction | { id: string; action: 'payUpi' | 'claimDialog' | 'disputeDialog' }) => void;
}) {
  const { p, cur, busy, onAct } = props;
  const who = p.from ? `${p.from.displayName} → ${p.to.displayName}` : `Fund → ${p.to.displayName}`;
  const details = [
    PAYMENT_METHOD[p.method],
    PAYMENT_STATUS[p.status],
    p.utr ? `ref ${p.utr}` : null,
    p.disputeReason ? `“${p.disputeReason}”` : null,
    p.closeReason && p.status === 'CANCELLED' ? p.closeReason : null,
  ].filter(Boolean);
  return (
    <List.Item
      title={`${who} · ${formatMoney(p.amount, cur)}`}
      description={() => (
        <View>
          <Text variant="bodySmall">{details.join(' · ')}</Text>
          <View style={styles.actions}>
            {p.canPayWithUpi && (
              <Button compact icon="qrcode" onPress={() => onAct({ id: p.id, action: 'payUpi' })}>
                Open UPI
              </Button>
            )}
            {p.canClaim && (
              <Button compact disabled={busy} onPress={() => onAct({ id: p.id, action: 'claimDialog' })}>
                I&apos;ve paid
              </Button>
            )}
            {p.canConfirm && (
              <Button
                compact
                mode="contained-tonal"
                disabled={busy}
                onPress={() => onAct({ id: p.id, action: 'confirm' })}
              >
                {p.status === 'DISPUTED' ? 'Resolve: received' : 'Confirm received'}
              </Button>
            )}
            {p.canDispute && (
              <Button compact disabled={busy} onPress={() => onAct({ id: p.id, action: 'disputeDialog' })}>
                Not received
              </Button>
            )}
            {p.canCancel && (
              <Button compact disabled={busy} onPress={() => onAct({ id: p.id, action: 'cancel' })}>
                {p.status === 'DISPUTED' ? 'Resolve: not paid' : 'Withdraw'}
              </Button>
            )}
            {!isOpenPayment(p) && <Chip compact>{PAYMENT_STATUS[p.status]}</Chip>}
          </View>
        </View>
      )}
    />
  );
}

const OTHER_METHODS: Exclude<PaymentMethod, 'UPI'>[] = ['CASH', 'BANK_TRANSFER', 'OTHER'];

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
  const [method, setMethod] = useState<Exclude<PaymentMethod, 'UPI'>>('CASH');
  const [utr, setUtr] = useState('');
  // One key per dialog: a retry after a network error cannot record the payment twice.
  const [key] = useState(newIdempotencyKey);
  const valid = validPartialAmount(amount, step.amount);
  const ref = method === 'BANK_TRANSFER' ? normalizeUtr(utr) : '';
  const receiving = step.to.id === props.meId;

  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>Record payment</Dialog.Title>
        <Dialog.Content style={styles.dialog}>
          <Text>{describeStep(step, plan.currency, props.meId)}</Text>
          <SegmentedButtons
            value={method}
            onValueChange={(v) => setMethod(v as typeof method)}
            buttons={OTHER_METHODS.map((m) => ({ value: m, label: PAYMENT_METHOD[m] }))}
          />
          <TextInput
            mode="outlined"
            label="Amount paid"
            keyboardType="decimal-pad"
            value={amount}
            onChangeText={setAmount}
            error={amount !== '' && valid === null}
          />
          {method === 'BANK_TRANSFER' && (
            <>
              <TextInput
                mode="outlined"
                label="Bank reference (UTR), optional"
                keyboardType="number-pad"
                value={utr}
                onChangeText={setUtr}
                error={ref === null}
              />
              <HelperText type="error" visible={ref === null}>
                The reference is 12 digits.
              </HelperText>
            </>
          )}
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
            disabled={valid === null || ref === null || record.isPending}
            loading={record.isPending}
            onPress={() =>
              record.mutate(
                {
                  input: {
                    settlementId: plan.id,
                    stepId: step.id,
                    amount: valid!,
                    method,
                    ...(ref ? { utr: ref } : {}),
                  },
                  key,
                },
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

function StartUpiDialog(props: {
  groupId: string;
  plan: Settlement;
  step: Step;
  meId?: string;
  onClose: () => void;
  onStarted: (paymentId: string) => void;
}) {
  const { step, plan } = props;
  const start = useStartUpi(props.groupId);
  const [amount, setAmount] = useState(step.amount);
  const [key] = useState(newIdempotencyKey);
  const valid = validPartialAmount(amount, step.amount);

  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>Pay by UPI</Dialog.Title>
        <Dialog.Content style={styles.dialog}>
          <Text>{describeStep(step, plan.currency, props.meId)}</Text>
          <TextInput
            mode="outlined"
            label="Amount to pay"
            keyboardType="decimal-pad"
            value={amount}
            onChangeText={setAmount}
            error={amount !== '' && valid === null}
          />
          <Text variant="bodySmall">
            Your UPI app opens with {step.to.displayName}&apos;s UPI ID and the amount filled in. You enter
            your PIN there; TripLedger never sees it.
          </Text>
          <FormError error={start.error} />
        </Dialog.Content>
        <Dialog.Actions>
          <Button onPress={props.onClose}>Cancel</Button>
          <Button
            disabled={valid === null || start.isPending}
            loading={start.isPending}
            onPress={() =>
              start.mutate(
                { input: { settlementId: plan.id, stepId: step.id, amount: valid! }, key },
                { onSuccess: (p) => props.onStarted(p.id) },
              )
            }
          >
            Continue
          </Button>
        </Dialog.Actions>
      </Dialog>
    </Portal>
  );
}

function UpiDialog(props: { groupId: string; paymentId: string; onClose: () => void }) {
  const link = useUpiLink(props.groupId, props.paymentId);
  const claim = usePaymentAction(props.groupId);
  const [utr, setUtr] = useState('');
  const [noApp, setNoApp] = useState(false);
  const ref = normalizeUtr(utr);
  const l = link.data;

  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>Pay by UPI</Dialog.Title>
        <Dialog.ScrollArea>
          <ScrollView contentContainerStyle={styles.dialog}>
            {!l ? (
              <LoadingView error={link.error} onRetry={() => void link.refetch()} />
            ) : (
              <>
                <Text variant="titleMedium">
                  {l.payeeName} · {formatMoney(l.amount, 'INR')}
                </Text>
                <Text selectable>{l.payeeVpa}</Text>
                <Button
                  mode="contained"
                  icon="open-in-app"
                  onPress={() =>
                    void Linking.openURL(l.uri).catch(() => {
                      setNoApp(true);
                    })
                  }
                >
                  Open UPI app
                </Button>
                {noApp && (
                  <HelperText type="info" visible>
                    No UPI app found on this phone. Scan the QR code from a phone that has one.
                  </HelperText>
                )}
                <Image
                  accessibilityLabel={`UPI QR code to pay ${l.payeeName}`}
                  source={{ uri: `data:image/png;base64,${l.qrPngBase64}` }}
                  style={styles.qr}
                />
                <Text variant="bodySmall">
                  Reference {l.txnRef}. The link stays open until{' '}
                  {new Date(l.expiresAt).toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' })}.
                </Text>
                <Text variant="titleSmall">After paying</Text>
                <TextInput
                  mode="outlined"
                  label="UPI reference no. (UTR), optional"
                  keyboardType="number-pad"
                  value={utr}
                  onChangeText={setUtr}
                  error={ref === null}
                />
                <HelperText type={ref === null ? 'error' : 'info'} visible>
                  {ref === null
                    ? 'The reference is 12 digits.'
                    : `Shown in your UPI app after paying. It helps ${l.payeeName} find the payment.`}
                </HelperText>
                <FormError error={claim.error} />
              </>
            )}
          </ScrollView>
        </Dialog.ScrollArea>
        <Dialog.Actions>
          <Button onPress={props.onClose}>Later</Button>
          <Button
            disabled={!l || ref === null || claim.isPending}
            loading={claim.isPending}
            onPress={() =>
              claim.mutate(
                { id: props.paymentId, action: 'claim', ...(ref ? { utr: ref } : {}) },
                { onSuccess: props.onClose },
              )
            }
          >
            I&apos;ve paid
          </Button>
        </Dialog.Actions>
      </Dialog>
    </Portal>
  );
}

function ClaimDialog(props: { groupId: string; payment: Payment; onClose: () => void }) {
  const claim = usePaymentAction(props.groupId);
  const [utr, setUtr] = useState('');
  const ref = normalizeUtr(utr);
  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>I&apos;ve paid</Dialog.Title>
        <Dialog.Content style={styles.dialog}>
          <Text>
            {props.payment.to.displayName} will be asked to confirm{' '}
            {formatMoney(props.payment.amount, props.payment.currency)} arrived.
          </Text>
          <TextInput
            mode="outlined"
            label="UPI reference no. (UTR), optional"
            keyboardType="number-pad"
            value={utr}
            onChangeText={setUtr}
            error={ref === null}
          />
          <HelperText type="error" visible={ref === null}>
            The reference is 12 digits.
          </HelperText>
          <FormError error={claim.error} />
        </Dialog.Content>
        <Dialog.Actions>
          <Button onPress={props.onClose}>Cancel</Button>
          <Button
            disabled={ref === null || claim.isPending}
            loading={claim.isPending}
            onPress={() =>
              claim.mutate(
                { id: props.payment.id, action: 'claim', ...(ref ? { utr: ref } : {}) },
                { onSuccess: props.onClose },
              )
            }
          >
            I&apos;ve paid
          </Button>
        </Dialog.Actions>
      </Dialog>
    </Portal>
  );
}

function DisputeDialog(props: { groupId: string; payment: Payment; onClose: () => void }) {
  const dispute = usePaymentAction(props.groupId);
  const [reason, setReason] = useState('');
  const p = props.payment;
  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>Not received?</Dialog.Title>
        <Dialog.Content style={styles.dialog}>
          <Text>
            {p.carriedOutBy.displayName} says they paid you {formatMoney(p.amount, p.currency)}
            {p.utr ? ` (ref ${p.utr})` : ''}. Check your bank or UPI app first. A dispute goes to the group
            admins, who decide.
          </Text>
          <TextInput
            mode="outlined"
            label="What's wrong?"
            value={reason}
            onChangeText={setReason}
            maxLength={500}
          />
          <FormError error={dispute.error} />
        </Dialog.Content>
        <Dialog.Actions>
          <Button onPress={props.onClose}>Cancel</Button>
          <Button
            disabled={reason.trim() === '' || dispute.isPending}
            loading={dispute.isPending}
            onPress={() =>
              dispute.mutate(
                { id: p.id, action: 'dispute', reason: reason.trim() },
                { onSuccess: props.onClose },
              )
            }
          >
            Dispute
          </Button>
        </Dialog.Actions>
      </Dialog>
    </Portal>
  );
}

function UpiIdRow(props: {
  groupId: string;
  member: MemberRef;
  editable: boolean;
  isMe: boolean;
  onEdit: () => void;
}) {
  const id = useUpiId(props.groupId, props.member.id);
  return (
    <List.Item
      title={props.isMe ? 'You' : props.member.displayName}
      description={id.data ? (id.data.upiVpa ?? 'No UPI ID yet') : ' '}
      right={() =>
        props.editable ? (
          <Button compact onPress={props.onEdit}>
            {id.data?.upiVpa ? 'Change' : 'Add'}
          </Button>
        ) : null
      }
    />
  );
}

function UpiIdDialog(props: { groupId: string; member: MemberRef; isMe: boolean; onClose: () => void }) {
  const current = useUpiId(props.groupId, props.member.id);
  const save = useSetUpiId(props.groupId, props.member.id);
  const [value, setValue] = useState(current.data?.upiVpa ?? '');
  const vpa = normalizeVpa(value);
  return (
    <Portal>
      <Dialog visible onDismiss={props.onClose}>
        <Dialog.Title>{props.isMe ? 'Your UPI ID' : `${props.member.displayName}'s UPI ID`}</Dialog.Title>
        <Dialog.Content style={styles.dialog}>
          <TextInput
            mode="outlined"
            label="UPI ID"
            placeholder="name@okaxis"
            autoCapitalize="none"
            autoCorrect={false}
            value={value}
            onChangeText={setValue}
            error={vpa === null}
          />
          <HelperText type={vpa === null ? 'error' : 'info'} visible>
            {vpa === null
              ? 'A UPI ID looks like name@bank.'
              : props.isMe
                ? 'Used in this group only. Your profile UPI ID applies when this is empty.'
                : 'For someone not on the app, or to correct theirs in this group. Only a UPI ID is stored.'}
          </HelperText>
          <FormError error={save.error} />
        </Dialog.Content>
        <Dialog.Actions>
          <Button onPress={props.onClose}>Cancel</Button>
          <Button
            disabled={vpa === null || save.isPending}
            loading={save.isPending}
            onPress={() => save.mutate(vpa!, { onSuccess: props.onClose })}
          >
            Save
          </Button>
        </Dialog.Actions>
      </Dialog>
    </Portal>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  row: { flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 4, marginTop: 4 },
  actions: { flexDirection: 'row', alignItems: 'center', flexWrap: 'wrap', gap: 4 },
  dialog: { gap: 8, paddingVertical: 8 },
  qr: { width: 220, height: 220, alignSelf: 'center' },
  muted: { opacity: 0.7 },
});
