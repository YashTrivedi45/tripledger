import { router } from 'expo-router';
import { useState } from 'react';
import { StyleSheet, View } from 'react-native';
import { Button, HelperText, TextInput } from 'react-native-paper';

import { Screen } from '@/components/Screen';
import { normalizeInviteCode } from '@/lib/inviteCode';

export default function EnterCodeScreen() {
  const [input, setInput] = useState('');
  const code = normalizeInviteCode(input);

  return (
    <Screen>
      <View style={styles.content}>
        <TextInput
          label="Invite code or link"
          mode="outlined"
          value={input}
          onChangeText={setInput}
          autoCapitalize="characters"
          autoCorrect={false}
          placeholder="ABCDE-12345"
          error={input.trim().length >= 10 && !code}
        />
        <HelperText type="info">Ask the group admin for the code or link.</HelperText>
        <Button
          mode="contained"
          disabled={!code}
          onPress={() => code && router.replace({ pathname: '/join/[code]', params: { code } })}
        >
          Continue
        </Button>
      </View>
    </Screen>
  );
}

const styles = StyleSheet.create({ content: { padding: 16, gap: 8 } });
