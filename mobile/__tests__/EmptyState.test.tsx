import { render, screen } from '@testing-library/react-native';
import { PaperProvider } from 'react-native-paper';

import { EmptyState } from '@/components/EmptyState';

describe('EmptyState', () => {
  it('renders title and message', async () => {
    await render(
      <PaperProvider>
        <EmptyState icon="receipt" title="No expenses yet" message="Add one from the chat." />
      </PaperProvider>,
    );
    expect(screen.getByText('No expenses yet')).toBeOnTheScreen();
    expect(screen.getByText('Add one from the chat.')).toBeOnTheScreen();
  });
});
