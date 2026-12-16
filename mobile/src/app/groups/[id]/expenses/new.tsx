import { onlineManager, useQuery } from '@tanstack/react-query';
import { router, Stack, useLocalSearchParams } from 'expo-router';
import { useMemo, useRef, useState } from 'react';
import { ScrollView, StyleSheet, View } from 'react-native';
import { Button, Checkbox, Chip, HelperText, SegmentedButtons, Text, TextInput } from 'react-native-paper';

import { CATEGORIES, type Category, type Expense, SPLIT_TYPES, type SplitType } from '@/api/finance';
import type { Member } from '@/api/schemas';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import {
  CATEGORY_LABELS,
  emptyForm,
  type ExpenseForm,
  fromExpense,
  type PayerMode,
  SPLIT_LABELS,
  toInput,
  validate,
} from '@/features/finance/form';
import { finance, useCorrectExpense, useCreateExpense, useExpense } from '@/features/finance/queries';
import { useDebounced } from '@/features/finance/useDebounced';
import { useGroup, useMembers } from '@/features/groups/queries';
import { todayIso } from '@/lib/dates';
import { isOfflineError, outbox } from '@/features/offline';
import { useIsOnline } from '@/features/offline/network';
import { newIdempotencyKey } from '@/lib/ids';
import { formatMoney } from '@/lib/money';

/** Add an expense, or (with ?correct=<expenseId>) correct one. */
export default function ExpenseFormScreen() {
  const { id, correct, fund } = useLocalSearchParams<{ id: string; correct?: string; fund?: string }>();
  const group = useGroup(id);
  const members = useMembers(id);
  const original = useExpense(id, correct ?? '');
  const waitingForOriginal = !!correct && !original.data;

  if (!group.data || !members.data || waitingForOriginal) {
    return (
      <Screen>
        <LoadingView error={group.error ?? members.error ?? (correct ? original.error : null)} />
      </Screen>
    );
  }
  return (
    <Form
      groupId={id}
      currency={group.data.currency}
      fundEnabled={group.data.fund.enabled}
      myMemberId={group.data.me?.memberId ?? null}
      members={members.data.filter((m) => m.status === 'ACTIVE')}
      original={correct ? original.data : undefined}
      payFromFund={fund === '1'}
    />
  );
}

function Form(props: {
  groupId: string;
  currency: string;
  fundEnabled: boolean;
  myMemberId: string | null;
  members: Member[];
  original?: Expense;
  payFromFund: boolean;
}) {
  const { groupId, currency, members, original } = props;
  // One clientRef and Idempotency-Key per form: a retry after a timeout cannot record the expense twice.
  const idempotencyKey = useRef(newIdempotencyKey());
  const [form, setForm] = useState<ExpenseForm>(() => {
    const clientRef = `e-${newIdempotencyKey().replace(/-/g, '')}`;
    return original
      ? fromExpense(clientRef, original)
      : emptyForm(clientRef, todayIso(), {
          payerMode: props.payFromFund ? 'FUND' : 'MEMBER',
          payerId: props.myMemberId,
          participantIds: members.map((m) => m.id),
        });
  });
  const [reason, setReason] = useState('');
  const [touched, setTouched] = useState(false);
  const create = useCreateExpense(groupId);
  const correctMutation = useCorrectExpense(groupId, original?.id ?? '');
  const mutation = original ? correctMutation : create;
  const online = useIsOnline();

  const errors = validate(form);
  const input = useMemo(() => toInput(form), [form]);
  const debounced = useDebounced(input, 400);
  const preview = useQuery({
    queryKey: ['finance', groupId, 'preview', JSON.stringify(debounced)],
    queryFn: () => finance.preview(groupId, debounced!),
    enabled: debounced !== null,
    retry: false,
  });

  const set = (patch: Partial<ExpenseForm>) => setForm((f) => ({ ...f, ...patch }));
  const toggle = (memberId: string) =>
    set({
      participantIds: form.participantIds.includes(memberId)
        ? form.participantIds.filter((x) => x !== memberId)
        : [...form.participantIds, memberId],
    });

  function submit() {
    setTouched(true);
    if (!input || (original && !reason.trim())) return;
    const onSuccess = (e: Expense) =>
      router.replace({
        pathname: '/groups/[id]/expenses/[expenseId]',
        params: { id: groupId, expenseId: e.id },
      });
    if (original) {
      correctMutation.mutate(
        { input, reason: reason.trim(), idempotencyKey: idempotencyKey.current },
        { onSuccess },
      );
    } else {
      // Offline (or the connection drops mid-request): keep it on this phone and send it later with the same
      // key and clientRef, so it is recorded once however many times it is sent.
      const queue = () =>
        void outbox
          .enqueue({
            id: input.clientRef,
            kind: 'expense',
            groupId,
            idempotencyKey: idempotencyKey.current,
            input,
            summary: `${input.description} · ${formatMoney(input.amount, currency)}`,
          })
          .then(() => router.back());
      if (!onlineManager.isOnline()) return queue();
      create.mutate(
        { input, idempotencyKey: idempotencyKey.current },
        { onSuccess, onError: (e) => isOfflineError(e) && queue() },
      );
    }
  }

  const show = (field: keyof typeof errors) => (touched ? errors[field] : undefined);
  const payerModes: { value: PayerMode; label: string }[] = [
    { value: 'MEMBER', label: 'A person' },
    ...(props.fundEnabled
      ? [
          { value: 'FUND' as const, label: 'Fund' },
          { value: 'FUND_AND_MEMBER' as const, label: 'Fund + person' },
        ]
      : []),
  ];

  return (
    <Screen>
      <Stack.Screen options={{ title: original ? 'Correct expense' : 'Add expense' }} />
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <TextInput
          label="What for?"
          mode="outlined"
          value={form.description}
          onChangeText={(description) => set({ description })}
          maxLength={200}
          error={!!show('description')}
        />
        <Hint text={show('description')} />
        <View style={styles.row}>
          <TextInput
            style={styles.flex}
            label={`Amount (${currency})`}
            mode="outlined"
            value={form.amount}
            onChangeText={(amount) => set({ amount })}
            keyboardType="decimal-pad"
            error={!!show('amount')}
          />
          <TextInput
            style={styles.flex}
            label="Date (YYYY-MM-DD)"
            mode="outlined"
            value={form.expenseDate}
            onChangeText={(expenseDate) => set({ expenseDate })}
            keyboardType="numbers-and-punctuation"
            error={!!show('date')}
          />
        </View>
        <Hint text={show('amount') ?? show('date')} />

        <Text variant="titleSmall">Category</Text>
        <View style={styles.chips}>
          {CATEGORIES.map((c: Category) => (
            <Chip key={c} selected={form.category === c} onPress={() => set({ category: c })} compact>
              {CATEGORY_LABELS[c]}
            </Chip>
          ))}
        </View>

        <Text variant="titleSmall">Paid by</Text>
        {payerModes.length > 1 && (
          <SegmentedButtons
            value={form.payerMode}
            onValueChange={(v) => set({ payerMode: v as PayerMode })}
            buttons={payerModes}
          />
        )}
        {form.payerMode !== 'FUND' && (
          <View style={styles.chips}>
            {members.map((m) => (
              <Chip
                key={m.id}
                selected={form.payerId === m.id}
                onPress={() => set({ payerId: m.id })}
                compact
              >
                {m.displayName}
              </Chip>
            ))}
          </View>
        )}
        {form.payerMode === 'FUND_AND_MEMBER' && (
          <TextInput
            label="From the fund"
            mode="outlined"
            value={form.fundPart}
            onChangeText={(fundPart) => set({ fundPart })}
            keyboardType="decimal-pad"
            error={!!show('fundPart')}
          />
        )}
        <Hint text={show('payer') ?? show('fundPart')} />

        <Text variant="titleSmall">Split</Text>
        <SegmentedButtons
          value={form.splitType}
          onValueChange={(v) => set({ splitType: v as SplitType })}
          buttons={SPLIT_TYPES.map((t) => ({ value: t, label: SPLIT_LABELS[t] }))}
        />
        {members.map((m) => {
          const included = form.participantIds.includes(m.id);
          const share = preview.data?.splits.find((s) => s.member.id === m.id);
          return (
            <View key={m.id} style={styles.participant}>
              <Checkbox.Android
                status={included ? 'checked' : 'unchecked'}
                onPress={() => toggle(m.id)}
                accessibilityLabel={`${m.displayName} shares this`}
              />
              <Text style={styles.flex} onPress={() => toggle(m.id)}>
                {m.displayName}
              </Text>
              {included && form.splitType !== 'EQUAL' && (
                <TextInput
                  dense
                  style={styles.value}
                  mode="outlined"
                  value={form.values[m.id] ?? ''}
                  onChangeText={(v) => set({ values: { ...form.values, [m.id]: v } })}
                  keyboardType="decimal-pad"
                  placeholder={
                    form.splitType === 'PERCENTAGE' ? '%' : form.splitType === 'SHARES' ? '1' : '0.00'
                  }
                  accessibilityLabel={`${m.displayName} value`}
                />
              )}
              <Text style={styles.share}>{share ? formatMoney(share.amount, currency) : ''}</Text>
            </View>
          );
        })}
        <Hint text={errors.split && (touched || form.splitType !== 'EQUAL') ? errors.split : undefined} />
        {preview.error && <FormError error={preview.error} />}

        {original && (
          <TextInput
            label="Why the correction?"
            mode="outlined"
            value={reason}
            onChangeText={setReason}
            maxLength={300}
            error={touched && !reason.trim()}
          />
        )}
        <FormError error={mutation.error} />
        <Button mode="contained" onPress={submit} loading={mutation.isPending} disabled={mutation.isPending}>
          {original ? 'Save correction' : 'Save expense'}
        </Button>
        <HelperText type="info">
          {original
            ? 'The original stays on record. If it was confirmed, it is cancelled and the corrected one posted.'
            : online
              ? 'If someone else paid, they confirm it before it counts in balances.'
              : "You're offline: the expense is saved on this phone and sent when you reconnect."}
        </HelperText>
      </ScrollView>
    </Screen>
  );
}

function Hint({ text }: { text?: string }) {
  return text ? <HelperText type="error">{text}</HelperText> : null;
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 8 },
  row: { flexDirection: 'row', gap: 8 },
  flex: { flex: 1 },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  participant: { flexDirection: 'row', alignItems: 'center', gap: 4 },
  value: { width: 90 },
  share: { width: 96, textAlign: 'right' },
});
