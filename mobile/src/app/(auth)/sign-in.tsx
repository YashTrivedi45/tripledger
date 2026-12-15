import { Link, router, useLocalSearchParams } from 'expo-router';
import { useState } from 'react';
import { KeyboardAvoidingView, Platform, ScrollView, StyleSheet } from 'react-native';
import { Button, Text, TextInput } from 'react-native-paper';

import { sessionManager } from '@/api';
import { FormError } from '@/components/FormError';
import { Screen } from '@/components/Screen';
import { safeNext } from '@/features/auth/redirect';

export default function SignInScreen() {
  const { next } = useLocalSearchParams<{ next?: string }>();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<unknown>(null);

  async function submit() {
    setBusy(true);
    setError(null);
    try {
      await sessionManager.signIn(email.trim(), password);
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
          <Text variant="headlineMedium">TripLedger</Text>
          <Text variant="bodyMedium">Split trip expenses with your group, right from the chat.</Text>
          <TextInput
            label="Email"
            accessibilityLabel="Email"
            mode="outlined"
            value={email}
            onChangeText={setEmail}
            autoCapitalize="none"
            autoComplete="email"
            keyboardType="email-address"
            textContentType="username"
          />
          <TextInput
            label="Password"
            accessibilityLabel="Password"
            mode="outlined"
            value={password}
            onChangeText={setPassword}
            secureTextEntry
            autoComplete="current-password"
            textContentType="password"
            onSubmitEditing={submit}
          />
          <FormError error={error} />
          <Button
            mode="contained"
            onPress={submit}
            loading={busy}
            disabled={busy || !email.trim() || !password}
          >
            Sign in
          </Button>
          <Link href={{ pathname: '/register', params: next ? { next } : {} }} asChild>
            <Button mode="text">New here? Create an account</Button>
          </Link>
        </ScrollView>
      </KeyboardAvoidingView>
    </Screen>
  );
}

const styles = StyleSheet.create({
  flex: { flex: 1 },
  content: { padding: 24, gap: 12 },
});
