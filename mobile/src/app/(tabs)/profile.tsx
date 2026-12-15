import { useState } from 'react';
import { Alert, ScrollView, StyleSheet } from 'react-native';
import { Button, Divider, HelperText, Text, TextInput, useTheme } from 'react-native-paper';

import { api, sessionManager } from '@/api';
import { ApiError } from '@/api/errors';
import { profileApi } from '@/api/profile';
import type { User } from '@/api/schemas';
import { useSession } from '@/auth/session';
import { FormError } from '@/components/FormError';
import { Screen } from '@/components/Screen';

const profile = profileApi(api);

export default function ProfileScreen() {
  const user = useSession((s) => s.user);
  if (!user) return null;
  return <ProfileForm key={user.id} user={user} />;
}

function ProfileForm({ user }: { user: User }) {
  const theme = useTheme();
  const [displayName, setDisplayName] = useState(user.displayName);
  const [phone, setPhone] = useState(user.phone ?? '');
  const [upiVpa, setUpiVpa] = useState(user.upiVpa ?? '');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const [saved, setSaved] = useState(false);
  const apiError = error instanceof ApiError ? error : null;

  const dirty =
    displayName.trim() !== user.displayName ||
    phone.trim() !== (user.phone ?? '') ||
    upiVpa.trim() !== (user.upiVpa ?? '');

  async function save() {
    setBusy(true);
    setError(null);
    setSaved(false);
    try {
      const updated = await profile.update({
        displayName: displayName.trim(),
        phone: phone.trim(),
        upiVpa: upiVpa.trim(),
      });
      sessionManager.setUser(updated);
      setSaved(true);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }

  function signOutEverywhere() {
    Alert.alert('Sign out everywhere?', 'You will be signed out on all your devices.', [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Sign out', style: 'destructive', onPress: () => void sessionManager.signOut(true) },
    ]);
  }

  return (
    <Screen>
      <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
        <Text variant="bodyMedium">{user.email}</Text>
        <TextInput
          label="Name"
          mode="outlined"
          value={displayName}
          onChangeText={setDisplayName}
          maxLength={60}
          error={!!apiError?.fieldError('displayName')}
        />
        <TextInput
          label="Phone (optional)"
          mode="outlined"
          value={phone}
          onChangeText={setPhone}
          keyboardType="phone-pad"
          placeholder="+919876543210"
          error={!!apiError?.fieldError('phone')}
        />
        <TextInput
          label="UPI ID (optional)"
          mode="outlined"
          value={upiVpa}
          onChangeText={setUpiVpa}
          autoCapitalize="none"
          placeholder="name@bank"
          error={!!apiError?.fieldError('upiVpa')}
        />
        <HelperText type="info">
          Your UPI ID lets friends pay you back from their UPI app. We never ask for your UPI PIN.
        </HelperText>
        <FormError error={error} />
        {saved && <HelperText type="info">Saved.</HelperText>}
        <Button
          mode="contained"
          onPress={save}
          loading={busy}
          disabled={busy || !dirty || !displayName.trim()}
        >
          Save
        </Button>
        <Divider style={styles.divider} />
        <Button mode="outlined" icon="logout" onPress={() => void sessionManager.signOut()}>
          Sign out
        </Button>
        <Button textColor={theme.colors.error} onPress={signOutEverywhere}>
          Sign out on all devices
        </Button>
      </ScrollView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 8 },
  divider: { marginVertical: 16 },
});
