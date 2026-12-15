import { fireEvent, render, screen, waitFor } from '@testing-library/react-native';
import { PaperProvider } from 'react-native-paper';

import { ApiError } from '@/api/errors';

const mockSignIn = jest.fn();
const mockReplace = jest.fn();

jest.mock('@/api', () => ({ sessionManager: { signIn: (...a: unknown[]) => mockSignIn(...a) } }));
jest.mock('expo-router', () => ({
  router: { replace: (...a: unknown[]) => mockReplace(...a) },
  useLocalSearchParams: () => ({ next: '/join/ABCDE12345' }),
  Link: ({ children }: { children: React.ReactNode }) => children,
}));

// eslint-disable-next-line import/first
import SignInScreen from '@/app/(auth)/sign-in';

async function renderScreen() {
  await render(
    <PaperProvider>
      <SignInScreen />
    </PaperProvider>,
  );
}

describe('sign-in screen', () => {
  beforeEach(() => jest.clearAllMocks());

  it('signs in and continues to the pending invite', async () => {
    mockSignIn.mockResolvedValue(undefined);
    await renderScreen();
    await fireEvent.changeText(screen.getByLabelText('Email'), ' kedar@example.test ');
    await fireEvent.changeText(screen.getByLabelText('Password'), 'udaipur-trip-2026');
    await fireEvent.press(screen.getByText('Sign in'));
    await waitFor(() => expect(mockReplace).toHaveBeenCalledWith('/join/ABCDE12345'));
    expect(mockSignIn).toHaveBeenCalledWith('kedar@example.test', 'udaipur-trip-2026');
  });

  it('shows the server message when sign-in fails', async () => {
    mockSignIn.mockRejectedValue(
      new ApiError('http', 'HTTP 401', {
        status: 401,
        problem: { detail: 'Email or password is incorrect.' },
      }),
    );
    await renderScreen();
    await fireEvent.changeText(screen.getByLabelText('Email'), 'kedar@example.test');
    await fireEvent.changeText(screen.getByLabelText('Password'), 'wrong-password');
    await fireEvent.press(screen.getByText('Sign in'));
    expect(await screen.findByText('Email or password is incorrect.')).toBeOnTheScreen();
    expect(mockReplace).not.toHaveBeenCalled();
  });
});
