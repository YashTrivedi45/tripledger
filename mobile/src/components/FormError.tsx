import { HelperText } from 'react-native-paper';

import { ApiError } from '@/api/errors';

/** Shows the user-facing message of a failed request, if any. */
export function FormError({ error }: { error: unknown }) {
  if (!error) return null;
  const message = error instanceof ApiError ? error.userMessage : 'Something went wrong. Please try again.';
  return (
    <HelperText type="error" visible accessibilityLiveRegion="polite">
      {message}
    </HelperText>
  );
}
