import { onlineManager } from '@tanstack/react-query';
import { useLocalSearchParams } from 'expo-router';
import { useRef, useState } from 'react';
import { RefreshControl, ScrollView, StyleSheet, View } from 'react-native';
import { Button, Card, Chip, Divider, List, SegmentedButtons, Text, TextInput } from 'react-native-paper';

import type { Contribution, ContributionInput } from '@/api/finance';
import type { Group, Member } from '@/api/schemas';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import {
  useContributionAction,
  useContributions,
  useCreateContribution,
  useFund,
  useFundTransactions,
  useInvalidateFinance,
} from '@/features/finance/queries';
import { useGroup, useMembers } from '@/features/groups/queries';
import { isOfflineError, outbox } from '@/features/offline';
import { PendingSyncList } from '@/features/offline/PendingSyncList';
import { formatMessageTime } from '@/lib/dates';
import { newIdempotencyKey } from '@/lib/ids';
import { formatMoney, parseAmountInput } from '@/lib/money';

export default function FundScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const group = useGroup(id);
  const members = useMembers(id);
  const fund = useFund(id);
  const contributions = useContributions(id);
  const statement = useFundTransactions(id);
  const invalidate = useInvalidateFinance();

  if (!group.data || !members.data || !fund.data || !contributions.data) {
    return (
      <Screen>
        <LoadingView error={group.error ?? members.error ?? fund.error ?? contributions.error} />
      </Screen>
    );
  }
  const g = group.data;
  const f = fund.data;
  const cur = g.currency;
  if (!f.enabled) {
    return (
      <Screen>
        <LoadingView
          error={new Error('This group has no common fund. An admin can turn it on in group settings.')}
        />
      </Screen>
    );
  }
  const canManage = g.me?.role === 'ADMIN' || !!g.me?.isCustodian;
  const writable = g.status === 'ACTIVE' || g.status === 'SETTLING';

  return (
    <Screen>
      <ScrollView
        contentContainerStyle={styles.content}
        refreshControl={
          <RefreshControl refreshing={fund.isRefetching} onRefresh={() => void invalidate(id)} />
        }
      >
        <Card>
          <Card.Content style={styles.gap}>
            <Text variant="labelLarge">In the fund</Text>
            <Text variant="displaySmall">{formatMoney(f.balance, cur)}</Text>
            <Text variant="bodyMedium">
              Collected {formatMoney(f.collected, cur)} · spent {formatMoney(f.spent, cur)}
              {f.expected ? ` · target ${formatMoney(f.expected, cur)}` : ''}
            </Text>
            {f.pending !== '0.00' && (
              <Text variant="bodyMedium">
                {formatMoney(f.pending, cur)} reported, waiting for confirmation
              </Text>
            )}
            {f.custodian && <Text variant="bodySmall">Held by {f.custodian.displayName}</Text>}
          </Card.Content>
        </Card>

        {writable && <ContributionForm group={g} members={members.data} canManage={canManage} />}
        <PendingSyncList groupId={id} kind="contribution" />

        <List.Subheader>Contributions</List.Subheader>
        {contributions.data.length === 0 && <Text variant="bodyMedium">No contributions yet.</Text>}
        {contributions.data.map((c) => (
          <ContributionRow key={c.id} groupId={id} currency={cur} contribution={c} />
        ))}

        <Divider />
        <List.Subheader>Who has paid in</List.Subheader>
        {f.perMember.map((m) => (
          <List.Item
            key={m.member.id}
            title={m.member.displayName}
            description={
              m.remaining && m.remaining !== '0.00'
                ? `${formatMoney(m.remaining, cur)} still to give`
                : undefined
            }
            right={() => <Text variant="bodyLarge">{formatMoney(m.contributed, cur)}</Text>}
          />
        ))}

        <Divider />
        <List.Subheader>Fund statement</List.Subheader>
        {(statement.data ?? []).map((t) => (
          <List.Item
            key={t.id}
            title={t.description ?? t.type}
            description={`${formatMessageTime(t.occurredAt)} · balance ${formatMoney(t.balanceAfter, cur)}`}
            right={() => <Text variant="bodyLarge">{formatMoney(t.amount, cur, { signed: true })}</Text>}
          />
        ))}
      </ScrollView>
    </Screen>
  );
}

function ContributionForm({
  group,
  members,
  canManage,
}: {
  group: Group;
  members: Member[];
  canManage: boolean;
}) {
  const [amount, setAmount] = useState(group.fund.targetPerMember ?? '');
  const [method, setMethod] = useState<ContributionInput['method']>('UPI');
  const [reference, setReference] = useState('');
  const [memberId, setMemberId] = useState(group.me?.memberId ?? '');
  const keys = useRef({ clientRef: `c-${newIdempotencyKey().replace(/-/g, '')}`, idem: newIdempotencyKey() });
  const create = useCreateContribution(group.id);
  const parsed = parseAmountInput(amount);

  function submit() {
    if (!parsed) return;
    const idempotencyKey = keys.current.idem;
    const input: ContributionInput = {
      clientRef: keys.current.clientRef,
      memberId: memberId || undefined,
      amount: parsed,
      method,
      reference: reference.trim() || undefined,
    };
    const reset = () => {
      // A new form, new keys.
      keys.current = {
        clientRef: `c-${newIdempotencyKey().replace(/-/g, '')}`,
        idem: newIdempotencyKey(),
      };
      setReference('');
    };
    // Offline: keep it on this phone and send it later with the same key, so it is recorded once.
    const queue = () => {
      const who = members.find((m) => m.id === input.memberId)?.displayName;
      void outbox
        .enqueue({
          id: input.clientRef,
          kind: 'contribution',
          groupId: group.id,
          idempotencyKey,
          input,
          summary: `${who ? `${who} · ` : ''}${formatMoney(input.amount, group.currency)} (${input.method})`,
        })
        .then(reset);
    };
    if (!onlineManager.isOnline()) return queue();
    create.mutate(
      { idempotencyKey, input },
      { onSuccess: reset, onError: (e) => isOfflineError(e) && queue() },
    );
  }

  return (
    <Card>
      <Card.Title title={canManage ? 'Record money received' : 'I gave money to the fund'} />
      <Card.Content style={styles.gap}>
        {canManage && (
          <View style={styles.chips}>
            {members
              .filter((m) => m.status === 'ACTIVE')
              .map((m) => (
                <Chip key={m.id} compact selected={memberId === m.id} onPress={() => setMemberId(m.id)}>
                  {m.displayName}
                </Chip>
              ))}
          </View>
        )}
        <TextInput
          label={`Amount (${group.currency})`}
          mode="outlined"
          value={amount}
          onChangeText={setAmount}
          keyboardType="decimal-pad"
          error={amount.trim() !== '' && !parsed}
        />
        <SegmentedButtons
          value={method}
          onValueChange={(v) => setMethod(v as ContributionInput['method'])}
          buttons={[
            { value: 'UPI', label: 'UPI' },
            { value: 'CASH', label: 'Cash' },
            { value: 'BANK', label: 'Bank' },
          ]}
        />
        {method !== 'CASH' && (
          <TextInput
            label="Reference (UTR), optional"
            mode="outlined"
            value={reference}
            onChangeText={setReference}
            maxLength={40}
          />
        )}
        <FormError error={create.error} />
        <Button
          mode="contained"
          onPress={submit}
          disabled={!parsed || create.isPending}
          loading={create.isPending}
        >
          {canManage ? 'Record' : 'Report to the fund holder'}
        </Button>
        {!canManage && (
          <Text variant="bodySmall">It counts once the fund holder confirms they received it.</Text>
        )}
      </Card.Content>
    </Card>
  );
}

function ContributionRow({
  groupId,
  currency,
  contribution: c,
}: {
  groupId: string;
  currency: string;
  contribution: Contribution;
}) {
  const action = useContributionAction(groupId);
  const status =
    c.status === 'PROPOSED'
      ? 'waiting for confirmation'
      : c.status === 'CONFIRMED'
        ? 'received'
        : c.status.toLowerCase();
  return (
    <View>
      <List.Item
        title={`${c.member.displayName} · ${formatMoney(c.amount, currency)}`}
        description={`${c.method}${c.reference ? ` ${c.reference}` : ''} · ${status}`}
      />
      {c.actions.includes('CONFIRM') && (
        <View style={styles.rowActions}>
          <Button
            compact
            mode="contained-tonal"
            disabled={action.isPending}
            onPress={() => action.mutate({ id: c.id, action: 'CONFIRM' })}
          >
            Received
          </Button>
          <Button
            compact
            disabled={action.isPending}
            onPress={() => action.mutate({ id: c.id, action: 'REJECT', reason: 'Not received' })}
          >
            Not received
          </Button>
        </View>
      )}
      <FormError error={action.error} />
    </View>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  gap: { gap: 8 },
  chips: { flexDirection: 'row', flexWrap: 'wrap', gap: 6 },
  rowActions: { flexDirection: 'row', gap: 8, paddingLeft: 16 },
});
