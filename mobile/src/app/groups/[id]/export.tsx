import { useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { RefreshControl, ScrollView, StyleSheet } from 'react-native';
import { ActivityIndicator, Button, Card, List, Text } from 'react-native-paper';

import type { ExportJob } from '@/api/dashboard';
import { FormError } from '@/components/FormError';
import { LoadingView } from '@/components/LoadingView';
import { Screen } from '@/components/Screen';
import { deviceFiles } from '@/features/dashboard/deviceFiles';
import { exportFailureText, saveWorkbook } from '@/features/dashboard/exportFile';
import { fileSize } from '@/features/dashboard/format';
import {
  dashboards,
  isWorking,
  useExportJob,
  useExports,
  useStartExport,
} from '@/features/dashboard/queries';
import { useGroup } from '@/features/groups/queries';
import { formatMessageTime } from '@/lib/dates';

/**
 * Admin: build the trip workbook (10 sheets, with formulas) and save or share it. The server checks every total
 * in the file against the ledger before it offers it for download.
 */
export default function ExportScreen() {
  const { id } = useLocalSearchParams<{ id: string }>();
  const group = useGroup(id);
  const list = useExports(id);
  const start = useStartExport(id);
  const [current, setCurrent] = useState<string | null>(null);
  const job = useExportJob(id, current);
  const [saving, setSaving] = useState<string | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [savedTo, setSavedTo] = useState<string | null>(null);

  if (!group.data || !list.data) {
    return (
      <Screen>
        <LoadingView error={group.error ?? list.error} onRetry={() => void list.refetch()} />
      </Screen>
    );
  }
  if (group.data.me?.role !== 'ADMIN') {
    return (
      <Screen>
        <LoadingView error={new Error('Only group admins can export the trip.')} />
      </Screen>
    );
  }

  const latest = job.data ?? list.data[0] ?? null;
  const working = isWorking(latest) || start.isPending;

  const save = async (j: ExportJob) => {
    setError(null);
    setSavedTo(null);
    setSaving(j.id);
    try {
      const r = await saveWorkbook(() => dashboards.downloadLink(id, j.id), deviceFiles);
      if (r.kind === 'saved') setSavedTo(r.uri);
    } catch (e) {
      setError(e);
    } finally {
      setSaving(null);
    }
  };

  return (
    <Screen>
      <ScrollView
        contentContainerStyle={styles.content}
        refreshControl={
          <RefreshControl refreshing={list.isRefetching} onRefresh={() => void list.refetch()} />
        }
      >
        <Card>
          <Card.Content style={styles.gap}>
            <Text variant="titleMedium">Trip workbook</Text>
            <Text variant="bodyMedium">
              Dashboard, members, chat history, collections, expenses, balances, fund ledger, settlement plan,
              payments and the audit log, in one Excel file. Totals are formulas, checked against the ledger
              before the file is offered.
            </Text>
            <Button
              mode="contained"
              icon="microsoft-excel"
              loading={working}
              disabled={working}
              onPress={() =>
                start.mutate(undefined, {
                  onSuccess: (j) => setCurrent(j.id),
                  onError: setError,
                })
              }
            >
              {working ? 'Preparing…' : 'Create workbook'}
            </Button>
            {latest && <Status job={latest} saving={saving === latest.id} onSave={() => void save(latest)} />}
            <FormError error={error} />
            {savedTo && (
              <Text variant="bodySmall">Sharing is not available here; the file was saved in the app.</Text>
            )}
          </Card.Content>
        </Card>

        {list.data.length > 1 && <List.Subheader>Earlier exports</List.Subheader>}
        {list.data.slice(1).map((j) => (
          <List.Item
            key={j.id}
            title={formatMessageTime(j.createdAt)}
            description={describe(j)}
            left={(p) => (
              <List.Icon {...p} icon={j.status === 'READY' ? 'file-excel' : 'file-alert-outline'} />
            )}
            right={() =>
              j.status === 'READY' ? (
                <Button compact loading={saving === j.id} onPress={() => void save(j)}>
                  Save
                </Button>
              ) : null
            }
          />
        ))}
      </ScrollView>
    </Screen>
  );
}

function Status({ job, saving, onSave }: { job: ExportJob; saving: boolean; onSave: () => void }) {
  if (isWorking(job)) {
    return (
      <Text variant="bodyMedium" accessibilityLiveRegion="polite">
        <ActivityIndicator size={12} /> Building and checking the workbook…
      </Text>
    );
  }
  if (job.status === 'FAILED') {
    return (
      <Text variant="bodyMedium" accessibilityLiveRegion="polite">
        {exportFailureText(job.failure)}
      </Text>
    );
  }
  if (job.status === 'EXPIRED') {
    return <Text variant="bodyMedium">The last file has expired. Create a new one.</Text>;
  }
  return (
    <>
      <Text variant="bodyMedium" accessibilityLiveRegion="polite">
        Ready: {job.fileName} {job.sizeBytes ? `(${fileSize(job.sizeBytes)})` : ''}
      </Text>
      <Button mode="contained-tonal" icon="share-variant" loading={saving} disabled={saving} onPress={onSave}>
        Save or share
      </Button>
      {job.expiresAt && <Text variant="bodySmall">Available until {formatMessageTime(job.expiresAt)}</Text>}
    </>
  );
}

function describe(j: ExportJob): string {
  switch (j.status) {
    case 'READY':
      return `${j.fileName ?? ''} ${fileSize(j.sizeBytes)}`.trim();
    case 'FAILED':
      return exportFailureText(j.failure);
    case 'EXPIRED':
      return 'Expired';
    default:
      return 'In progress';
  }
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 12 },
  gap: { gap: 10 },
});
