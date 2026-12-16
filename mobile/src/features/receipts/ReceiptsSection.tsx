import * as ImagePicker from 'expo-image-picker';
import { useState } from 'react';
import { Image, Linking, StyleSheet, View } from 'react-native';
import { Button, HelperText, List, Text } from 'react-native-paper';

import { FormError } from '@/components/FormError';

import { useAddReceipt, useExpenseReceipts, useReceiptView } from './queries';

/** Receipts attached to an expense: take a photo or pick one, and view them (links expire after a few minutes). */
export function ReceiptsSection({ groupId, expenseId }: { groupId: string; expenseId: string }) {
  const list = useExpenseReceipts(groupId, expenseId);
  const add = useAddReceipt(groupId, expenseId);
  const [open, setOpen] = useState<string | null>(null);
  const [denied, setDenied] = useState(false);

  async function pick(source: 'camera' | 'library') {
    setDenied(false);
    const permission =
      source === 'camera'
        ? await ImagePicker.requestCameraPermissionsAsync()
        : await ImagePicker.requestMediaLibraryPermissionsAsync();
    if (!permission.granted) {
      setDenied(true);
      return;
    }
    const options: ImagePicker.ImagePickerOptions = { mediaTypes: ['images'], quality: 1, exif: false };
    const result =
      source === 'camera'
        ? await ImagePicker.launchCameraAsync(options)
        : await ImagePicker.launchImageLibraryAsync(options);
    const asset = result.canceled ? undefined : result.assets[0];
    if (asset) {
      add.mutate({ uri: asset.uri, width: asset.width, height: asset.height });
    }
  }

  const receipts = list.data ?? [];
  return (
    <View style={styles.section}>
      <List.Subheader>Receipts</List.Subheader>
      {receipts.length === 0 && !list.isLoading && <Text variant="bodySmall">No receipt attached.</Text>}
      {receipts.map((r, i) => (
        <List.Item
          key={r.id}
          title={`Receipt ${i + 1}`}
          description={`${r.mime === 'application/pdf' ? 'PDF' : 'Photo'} · ${Math.ceil(r.sizeBytes / 1024)} KB`}
          left={(p) => <List.Icon {...p} icon={r.mime === 'application/pdf' ? 'file-pdf-box' : 'receipt'} />}
          onPress={() => setOpen(open === r.id ? null : r.id)}
        />
      ))}
      {open && <ReceiptPreview groupId={groupId} receiptId={open} />}
      <View style={styles.row}>
        <Button
          icon="camera"
          mode="outlined"
          loading={add.isPending}
          disabled={add.isPending}
          onPress={() => void pick('camera')}
        >
          Take photo
        </Button>
        <Button icon="image" mode="outlined" disabled={add.isPending} onPress={() => void pick('library')}>
          Choose
        </Button>
      </View>
      {denied && (
        <HelperText type="error">Allow camera or photo access in Settings to attach receipts.</HelperText>
      )}
      {add.data?.duplicateOf && (
        <HelperText type="info">This looks like a receipt already in the group.</HelperText>
      )}
      <FormError error={add.error} />
      <Text variant="bodySmall" style={styles.muted}>
        Photos are re-saved before upload, which removes location and other hidden details.
      </Text>
    </View>
  );
}

function ReceiptPreview({ groupId, receiptId }: { groupId: string; receiptId: string }) {
  const view = useReceiptView(groupId, receiptId);
  const url = view.data?.url?.url;
  if (!url) return <FormError error={view.error} />;
  if (view.data?.mime === 'application/pdf') {
    return (
      <Button icon="open-in-new" onPress={() => void Linking.openURL(url)}>
        Open PDF
      </Button>
    );
  }
  return (
    <Image source={{ uri: url }} style={styles.image} resizeMode="contain" accessibilityLabel="Receipt" />
  );
}

const styles = StyleSheet.create({
  section: { gap: 4 },
  row: { flexDirection: 'row', gap: 8, flexWrap: 'wrap' },
  image: { width: '100%', height: 360, borderRadius: 8 },
  muted: { opacity: 0.7 },
});
