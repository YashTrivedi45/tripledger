import { useState } from 'react';
import { Alert, ScrollView, StyleSheet } from 'react-native';
import { Button, Divider, HelperText, Text, TextInput, useTheme } from 'react-native-paper';

import { api, sessionManager } from '@/api';
import { ApiError } from '@/api/errors';
import { type DeletionCheck, profileApi } from '@/api/profile';
import type { User } from '@/api/schemas';
import { useSession } from '@/auth/session';
import { FormError } from '@/components/FormError';
import { Screen } from '@/components/Screen';
import { outbox } from '@/features/offline';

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

  // Expenses recorded offline and not yet sent are lost on sign-out: say so first.
  function signOut(everywhere: boolean) {
    const unsynced = outbox.store.getState().items.length;
    const run = async () => {
      await outbox.discardAll(user.id);
      await sessionManager.signOut(everywhere);
    };
    if (!everywhere && unsynced === 0) return void run();
    const message = [
      everywhere ? 'You will be signed out on all your devices.' : null,
      unsynced > 0
        ? `${unsynced} expense${unsynced === 1 ? '' : 's'} or contribution${unsynced === 1 ? '' : 's'} recorded ` +
          'offline have not been sent yet and will be lost.'
        : null,
    ]
      .filter(Boolean)
      .join(' ');
    Alert.alert(everywhere ? 'Sign out everywhere?' : 'Sign out?', message, [
      { text: 'Cancel', style: 'cancel' },
      { text: 'Sign out', style: 'destructive', onPress: () => void run() },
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
        <Button mode="outlined" icon="logout" onPress={() => signOut(false)}>
          Sign out
        </Button>
        <Button textColor={theme.colors.error} onPress={() => signOut(true)}>
          Sign out on all devices
        </Button>
        <Divider style={styles.divider} />
        <DeleteAccount userId={user.id} />
      </ScrollView>
    </Screen>
  );
}

/**
 * Deleting the account erases name, email, phone and UPI ID and signs out everywhere. The trip records stay in each
 * group under the member's name, because other people's balances depend on them.
 */
function DeleteAccount({ userId }: { userId: string }) {
  const theme = useTheme();
  const [check, setCheck] = useState<DeletionCheck | null>(null);
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function start() {
    setBusy(true);
    setError(null);
    try {
      setCheck(await profile.deletionCheck());
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }

  async function remove() {
    setBusy(true);
    setError(null);
    try {
      await profile.deleteAccount(password);
      await outbox.discardAll(userId);
      await sessionManager.forgetDeletedAccount();
    } catch (e) {
      setError(e);
      setBusy(false);
    }
  }

  function confirm() {
    Alert.alert(
      'Delete your account?',
      'This cannot be undone. Your profile is erased and you are signed out everywhere. Expenses and payments ' +
        'you were part of stay in your groups under your name.',
      [
        { text: 'Cancel', style: 'cancel' },
        { text: 'Delete', style: 'destructive', onPress: () => void remove() },
      ],
    );
  }

  if (!check) {
    return (
      <>
        <FormError error={error} />
        <Button textColor={theme.colors.error} onPress={() => void start()} loading={busy} disabled={busy}>
          Delete account
        </Button>
      </>
    );
  }
  if (!check.canDelete) {
    return (
      <>
        <Text variant="titleSmall">Before you can delete your account</Text>
        {check.blockers.map((b) => (
          <HelperText key={b} type="error">
            {b}
          </HelperText>
        ))}
        <Button onPress={() => setCheck(null)}>OK</Button>
      </>
    );
  }
  return (
    <>
      <Text variant="titleSmall">Delete account</Text>
      <Text variant="bodySmall">
        Your name, email, phone and UPI ID are erased and you are signed out on every device. Expenses and
        payments stay in your groups under your name, so group balances still add up.
      </Text>
      <TextInput
        label="Password"
        mode="outlined"
        secureTextEntry
        value={password}
        onChangeText={setPassword}
        autoComplete="current-password"
      />
      <FormError error={error} />
      <Button
        mode="contained"
        buttonColor={theme.colors.error}
        textColor={theme.colors.onError}
        onPress={confirm}
        loading={busy}
        disabled={busy || !password}
      >
        Delete my account
      </Button>
      <Button onPress={() => setCheck(null)} disabled={busy}>
        Cancel
      </Button>
    </>
  );
}

const styles = StyleSheet.create({
  content: { padding: 16, gap: 8 },
  divider: { marginVertical: 16 },
});
