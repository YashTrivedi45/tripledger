import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Redirect, router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { ScrollView, StyleSheet } from 'react-native';
import { Button, Card, HelperText, RadioButton, Text, TextInput } from 'react-native-paper';

import { ApiError } from '@/api/errors';
import { useSession } from '@/auth/session';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { groupKeys, groups } from '@/features/groups/queries';
import { formatDateRange } from '@/lib/dates';
import { normalizeInviteCode } from '@/lib/inviteCode';

const NEW_MEMBER = 'new';

export default function JoinScreen() {
  const { code: raw } = useLocalSearchParams<{ code: string }>();
  const status = useSession((s) => s.status);
  const code = normalizeInviteCode(raw ?? '');

  if (status !== 'signedIn') {
    return <Redirect href={{ pathname: '/sign-in', params: { next: `/join/${raw ?? ''}` } }} />;
  }
  if (!code) {
    return (
      <Screen>
        <LoadingView
          error={new ApiError('http', 'bad code', { problem: { detail: 'This invite code is invalid.' } })}
        />
      </Screen>
    );
  }
  return <JoinWithCode code={code} />;
}

function JoinWithCode({ code }: { code: string }) {
  const qc = useQueryClient();
  const preview = useQuery({
    queryKey: ['invitation', code],
    queryFn: () => groups.previewInvitation(code),
    retry: false,
  });
  const [choice, setChoice] = useState<string | null>(null);
  const [displayName, setDisplayName] = useState('');
  const accept = useMutation({
    mutationFn: () =>
      groups.acceptInvitation(code, {
        claimMemberId: choice && choice !== NEW_MEMBER ? choice : undefined,
        displayName: displayName.trim() || undefined,
      }),
    onSuccess: (group) => {
      qc.setQueryData(groupKeys.detail(group.id), group);
      void qc.invalidateQueries({ queryKey: groupKeys.all, exact: true });
      router.replace({ pathname: '/groups/[id]', params: { id: group.id } });
    },
  });

  const p = preview.data;
  if (!p) {
    return (
      <Screen>
        <LoadingView error={preview.error} onRetry={() => void preview.refetch()} />
      </Screen>
    );
  }

  const nameTaken = accept.error instanceof ApiError && accept.error.reason === 'display-name-taken';
  const placeholders = p.claimablePlaceholders;
  const selected = choice ?? (p.reservedForPlaceholder ? (placeholders[0]?.memberId ?? null) : null);
  const mustChoose = placeholders.length > 0 && !p.reservedForPlaceholder && choice === null;

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Card mode="outlined">
          <Card.Title title={p.groupName} subtitle={`${p.memberCount} members`} />
          <Card.Content>
            {formatDateRange(p.startDate, p.endDate) && (
              <Text variant="bodyMedium">{formatDateRange(p.startDate, p.endDate)}</Text>
            )}
            {p.invitedBy && <Text variant="bodySmall">Invited by {p.invitedBy}</Text>}
          </Card.Content>
        </Card>

        {p.alreadyMember ? (
          <Button
            mode="contained"
            onPress={() =>
              p.groupId && router.replace({ pathname: '/groups/[id]', params: { id: p.groupId } })
            }
          >
            You&apos;re already in this group — open it
          </Button>
        ) : (
          <>
            {placeholders.length > 0 && (
              <>
                <Text variant="titleMedium">
                  {p.reservedForPlaceholder ? 'This invite is for' : 'Are you one of these people?'}
                </Text>
                <RadioButton.Group onValueChange={setChoice} value={selected ?? ''}>
                  {placeholders.map((m) => (
                    <RadioButton.Item key={m.memberId} label={m.displayName} value={m.memberId} />
                  ))}
                  {!p.reservedForPlaceholder && (
                    <RadioButton.Item label="No, I'm someone else" value={NEW_MEMBER} />
                  )}
                </RadioButton.Group>
              </>
            )}
            {(selected === null || selected === NEW_MEMBER) && (
              <>
                <TextInput
                  label="Your name in this group (optional)"
                  mode="outlined"
                  value={displayName}
                  onChangeText={setDisplayName}
                  maxLength={40}
                  error={nameTaken}
                />
                <HelperText type={nameTaken ? 'error' : 'info'}>
                  {nameTaken
                    ? 'Someone in this group already has that name. Pick another.'
                    : 'Leave empty to use your profile name.'}
                </HelperText>
              </>
            )}
            {!nameTaken && <FormError error={accept.error} />}
            <Button
              mode="contained"
              onPress={() => accept.mutate()}
              loading={accept.isPending}
              disabled={accept.isPending || mustChoose}
            >
              Join group
            </Button>
          </>
        )}
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({ content: { padding: 16, gap: 12 } });
