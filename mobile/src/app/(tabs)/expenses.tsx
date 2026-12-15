import { EmptyState } from '@/components/EmptyState';
import { Screen } from '@/components/Screen';

export default function ExpensesScreen() {
  return (
    <Screen>
      <EmptyState
        icon="receipt"
        title="No expenses yet"
        message='Write something like "Kedar paid 5000 for villa advance" in a group chat.'
      />
    </Screen>
  );
}
