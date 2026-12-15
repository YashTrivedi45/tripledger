import { router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, StyleSheet } from 'react-native';
import { Button, HelperText, TextInput } from 'react-native-paper';

import { sessionManager } from '@/api';
import { ApiError } from '@/api/errors';
import { FormError } from '@/components/FormError';
import { Screen } from '@/components/Screen';
import { safeNext } from '@/features/auth/redirect';

const MIN_PASSWORD = 10;

export default function RegisterScreen() {
  const { next } = useLocalSearchParams<{ next?: string }>();
  const [displayName, setDisplayName] = useState('');
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  const apiError = error instanceof ApiError ? error : null;
  const passwordTooShort = password.length > 0 && password.length < MIN_PASSWORD;

  async function submit() {
    setBusy(true);
    setError(null);
    try {
      await sessionManager.register({ displayName: displayName.trim(), email: email.trim(), password });
      const target = safeNext(next);
      if (target) router.replace(target as never);
    } catch (e) {
      setError(e);
    } finally {
      setBusy(false);
    }
  }

  return (
    <Screen>
      <KeyboardAvoidingView style={styles.flex} behavior={Platform.OS === 'ios' ? 'padding' : undefined}>
        <ScrollView contentContainerStyle={styles.content} keyboardShouldPersistTaps="handled">
          <TextInput
            label="Your name"
            mode="outlined"
            value={displayName}
            onChangeText={setDisplayName}
            autoComplete="name"
            maxLength={60}
            error={!!apiError?.fieldError('displayName')}
          />
          <HelperText type="info">This is how your friends will see you in groups.</HelperText>
          <TextInput
            label="Email"
            mode="outlined"
            value={email}
            onChangeText={setEmail}
            autoCapitalize="none"
            autoComplete="email"
            keyboardType="email-address"
            error={!!apiError?.fieldError('email')}
          />
          <TextInput
            label="Password"
            mode="outlined"
            value={password}
            onChangeText={setPassword}
            secureTextEntry
            autoComplete="new-password"
            textContentType="newPassword"
            error={passwordTooShort || !!apiError?.fieldError('password')}
          />
          <HelperText type={passwordTooShort ? 'error' : 'info'}>
            At least {MIN_PASSWORD} characters.
          </HelperText>
          <FormError error={error} />
          <Button
            mode="contained"
            onPress={submit}
            loading={busy}
            disabled={busy || !displayName.trim() || !email.trim() || password.length < MIN_PASSWORD}
          >
            Create account
          </Button>
        </ScrollView>
      </KeyboardAvoidingView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  content: { padding: 24, gap: 4 },
});
