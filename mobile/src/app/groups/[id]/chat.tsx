import { FlashList } from '@shopify/flash-list';
import { router, Stack, useLocalSearchParams } from 'expo-router';
import { useEffect, useMemo, useRef, useState } from 'react';
import { Alert, AppState, KeyboardAvoidingView, Platform, StyleSheet, View } from 'react-native';
import { Banner, IconButton, Text, TextInput } from 'react-native-paper';

import { cardsByMessage, type Extraction, type ProposalEdits } from '@/api/assistant';
import { MAX_MESSAGE_LENGTH, type Message } from '@/api/chat';
import { ApiError } from '@/api/errors';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { AssistantCard } from '@/features/assistant/AssistantCard';
import { useAssistantAction, useExtractions } from '@/features/assistant/queries';
import { chat, chatController, useChatStore } from '@/features/chat';
import { typingLabel } from '@/features/chat/format';
import { MessageBubble, PendingBubble } from '@/features/chat/MessageBubble';
import { newestSeq, ordered, type PendingMessage } from '@/features/chat/model';
import { useGroup, useMembers } from '@/features/groups/queries';
import { spacing } from '@/theme';

type Row = { kind: 'message'; message: Message } | { kind: 'pending'; pending: PendingMessage };

const NO_PENDING: PendingMessage[] = [];

const isAssistant = (m: Message) => m.kind === 'AI_PROPOSAL' || m.kind === 'AI_CLARIFICATION';
const TYPING_SEND_INTERVAL_MS = 2000;

export default function ChatScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const group = useGroup(id);
  const members = useMembers(id);
  const groupChat = useChatStore((s) => s.chats[id]);
  const pending = useChatStore((s) => s.pending[id] ?? NO_PENDING);
  const typing = useChatStore((s) => s.typing[id]);
  const connection = useChatStore((s) => s.connection);
  const [loadError, setLoadError] = useState<unknown>(null);
  const [draft, setDraft] = useState('');
  const [editing, setEditing] = useState<Message | null>(null);
  const lastTypingSent = useRef(0);

  useEffect(() => {
    chatController.open(id).catch(setLoadError);
  }, [id]);
  const retryOpen = () => {
    setLoadError(null);
    chatController.open(id).catch(setLoadError);
  };

  const myMemberId = group.data?.me?.memberId;
  const isAdmin = group.data?.me?.role === 'ADMIN';
  const readOnly = group.data?.status === 'ARCHIVED' || groupChat?.removed === true;

  const names = useMemo(
    () => new Map((members.data ?? []).map((m) => [m.id, m.displayName] as const)),
    [members.data],
  );

  const rows = useMemo<Row[]>(() => {
    const confirmed = groupChat
      ? ordered(groupChat).map((message): Row => ({ kind: 'message', message }))
      : [];
    return [...confirmed, ...pending.map((p): Row => ({ kind: 'pending', pending: p }))];
  }, [groupChat, pending]);

  // Assistant cards: refetched whenever a new assistant message arrives.
  const cardVersion = useMemo(() => {
    const ai = (groupChat ? ordered(groupChat) : []).filter(isAssistant);
    return ai.at(-1)?.id ?? 'none';
  }, [groupChat]);
  const extractions = useExtractions(id, cardVersion);
  const cards = useMemo(() => cardsByMessage(extractions.data ?? []), [extractions.data]);
  const assistantAction = useAssistantAction(id);

  function runAssistant(action: Parameters<typeof assistantAction.mutate>[0]) {
    assistantAction.mutate(action, {
      onSuccess: (x: Extraction) => {
        if (x.status === 'CANCELLED' && x.reasonCode === 'use-form') {
          router.push({ pathname: '/groups/[id]/expenses/new', params: { id } });
        }
      },
      onError: (e) =>
        Alert.alert('Could not do that', e instanceof ApiError ? e.userMessage : 'Please try again.'),
    });
  }
  const onAnswer = (x: Extraction, value: string) => runAssistant({ type: 'answer', id: x.id, value });
  const onConfirm = (x: Extraction, edits?: ProposalEdits) =>
    runAssistant({ type: 'confirm', id: x.id, edits });
  const onReject = (x: Extraction) =>
    Alert.alert('Reject this proposal?', 'Nothing will be recorded.', [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Reject', style: 'destructive', onPress: () => runAssistant({ type: 'reject', id: x.id }) },
    ]);

  // Mark read while the conversation is on screen and the app is in front.
  const newest = groupChat ? newestSeq(groupChat) : 0;
  useEffect(() => {
    if (newest > 0 && AppState.currentState === 'active') void chatController.markRead(id, newest);
  }, [id, newest]);

  // The store drops each indicator a few seconds after the last typing signal.
  const typingNames = Object.keys(typing ?? {})
    .filter((memberId) => memberId !== myMemberId)
    .map((memberId) => names.get(memberId) ?? 'Someone');

  if (!groupChat?.loaded || !group.data) {
    return (
      <Screen>
        <LoadingView error={loadError ?? group.error} onRetry={retryOpen} />
      </Screen>
    );
  }

  function onChangeText(text: string) {
    setDraft(text);
    const t = Date.now();
    if (text && !editing && t - lastTypingSent.current > TYPING_SEND_INTERVAL_MS) {
      lastTypingSent.current = t;
      chatController.typing(id);
    }
  }

  async function submit() {
    const text = draft.trim();
    if (!text) return;
    if (editing) {
      const target = editing;
      try {
        await chatController.edit(id, target.id, text);
        setEditing(null);
        setDraft('');
      } catch (e) {
        Alert.alert('Could not edit', e instanceof ApiError ? e.userMessage : 'Please try again.');
      }
      return;
    }
    setDraft('');
    // Shown at once as "sending"; delivered (or retried later) in the background.
    void chatController.send(id, text);
  }

  function onLongPress(m: Message) {
    if (m.deleted || !m.senderMemberId) return;
    const mine = m.senderMemberId === myMemberId;
    const buttons: { text: string; style?: 'cancel' | 'destructive'; onPress?: () => void }[] = [];
    if (mine && m.kind === 'USER_TEXT' && !readOnly) {
      buttons.push({
        text: 'Edit',
        onPress: () => {
          setEditing(m);
          setDraft(m.text ?? '');
        },
      });
    }
    if (m.edited) buttons.push({ text: 'Earlier versions', onPress: () => void showHistory(m) });
    if ((mine || isAdmin) && !readOnly) {
      buttons.push({ text: 'Delete', style: 'destructive', onPress: () => confirmDelete(m) });
    }
    if (buttons.length === 0) return;
    Alert.alert('Message', undefined, [...buttons, { text: 'Cancel', style: 'cancel' }]);
  }

  async function showHistory(m: Message) {
    try {
      const versions = await chat.editHistory(id, m.id);
      Alert.alert('Earlier versions', versions.map((v) => `• ${v.text}`).join('\n') || 'None');
    } catch (e) {
      Alert.alert('Could not load', e instanceof ApiError ? e.userMessage : 'Please try again.');
    }
  }

  function confirmDelete(m: Message) {
    Alert.alert('Delete message?', 'Everyone will see that a message was deleted.', [
      { text: 'Cancel', style: 'cancel' },
      {
        text: 'Delete',
        style: 'destructive',
        onPress: () =>
          void chatController
            .remove(id, m.id)
            .catch((e) =>
              Alert.alert('Could not delete', e instanceof ApiError ? e.userMessage : 'Please try again.'),
            ),
      },
    ]);
  }

  function onPendingPress(p: PendingMessage) {
    if (p.status === 'sending') return;
    Alert.alert(p.status === 'rejected' ? 'Not sent' : 'Waiting to send', p.error, [
      { text: 'Try again', onPress: () => chatController.retry(id, p.clientMessageId) },
      {
        text: 'Delete',
        style: 'destructive',
        onPress: () => void chatController.discard(id, p.clientMessageId),
      },
      { text: 'Cancel', style: 'cancel' },
    ]);
  }

  const typingText = typingLabel(typingNames);

  return (
    <Screen>
      <Stack.Screen options={{ title: group.data.name }} />
      {connection !== 'online' && connection !== 'idle' && (
        <Banner visible icon="wifi-off">
          {connection === 'connecting'
            ? 'Connecting…'
            : 'Offline. Messages will send when you are back online.'}
        </Banner>
      )}
      <KeyboardAvoidingView
        style={styles.flex}
        behavior={Platform.OS === 'ios' ? 'padding' : undefined}
        keyboardVerticalOffset={90}
      >
        <FlashList
          data={rows}
          keyExtractor={(r) => (r.kind === 'message' ? r.message.id : `p-${r.pending.clientMessageId}`)}
          getItemType={(r) => (r.kind === 'message' ? r.message.kind : 'pending')}
          renderItem={({ item }) =>
            item.kind === 'message' && isAssistant(item.message) ? (
              <AssistantCard
                message={item.message}
                extraction={cards.get(item.message.id)}
                busy={assistantAction.isPending}
                onAnswer={onAnswer}
                onConfirm={onConfirm}
                onReject={onReject}
              />
            ) : item.kind === 'message' ? (
              <MessageBubble
                message={item.message}
                mine={item.message.senderMemberId === myMemberId}
                senderName={item.message.senderMemberId ? names.get(item.message.senderMemberId) : undefined}
                onLongPress={onLongPress}
              />
            ) : (
              <PendingBubble pending={item.pending} onPress={onPendingPress} />
            )
          }
          maintainVisibleContentPosition={{
            startRenderingFromBottom: true,
            autoscrollToBottomThreshold: 0.2,
          }}
          onStartReached={() => void chatController.loadOlder(id).catch(() => undefined)}
          ListEmptyComponent={
            <Text style={styles.empty} variant="bodyMedium">
              Say hello to the group 👋
            </Text>
          }
          contentContainerStyle={styles.list}
        />
        <Text variant="labelSmall" style={styles.typing} accessibilityLiveRegion="polite">
          {typingText ?? ' '}
        </Text>
        {readOnly ? (
          <Text style={styles.readOnly} variant="bodyMedium">
            {groupChat.removed ? 'You are no longer in this group.' : 'This group is archived.'}
          </Text>
        ) : (
          <View style={styles.composer}>
            {editing && (
              <IconButton
                icon="close"
                accessibilityLabel="Cancel editing"
                onPress={() => {
                  setEditing(null);
                  setDraft('');
                }}
              />
            )}
            <TextInput
              style={styles.input}
              mode="outlined"
              dense
              multiline
              placeholder={editing ? 'Edit message' : 'Message'}
              accessibilityLabel={editing ? 'Edit message' : 'Message'}
              value={draft}
              maxLength={MAX_MESSAGE_LENGTH}
              onChangeText={onChangeText}
            />
            <IconButton
              icon={editing ? 'check' : 'send'}
              mode="contained"
              accessibilityLabel={editing ? 'Save edit' : 'Send'}
              disabled={!draft.trim()}
              onPress={() => void submit()}
            />
          </View>
        )}
      </KeyboardAvoidingView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  list: { paddingHorizontal: spacing.sm, paddingVertical: spacing.sm },
  empty: { textAlign: 'center', opacity: 0.6, marginTop: spacing.xl },
  typing: { paddingHorizontal: spacing.md, opacity: 0.7 },
  composer: { flexDirection: 'row', alignItems: 'flex-end', padding: spacing.sm, gap: spacing.xs },
  input: { flex: 1, maxHeight: 140 },
  readOnly: { textAlign: 'center', padding: spacing.md, opacity: 0.7 },
});
