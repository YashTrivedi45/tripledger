import { messagePreview, typingLabel } from '@/features/chat/format';
import { formatMessageTime } from '@/lib/dates';

import { msg } from '../test-utils/chatData';

describe('chat formatting', () => {
  it('previews messages for the inbox', () => {
    expect(messagePreview(null)).toBeNull();
    expect(messagePreview(msg(1, 1, { text: 'Dinner\n at 9' }))).toBe('Dinner at 9');
    expect(messagePreview(msg(1, 1, { text: 'hi' }), 'mem-ankit')).toBe('You: hi');
    expect(messagePreview(msg(1, 1, { deleted: true, text: null }))).toBe('Message deleted');
  });

  it('describes who is typing', () => {
    expect(typingLabel([])).toBeNull();
    expect(typingLabel(['Ankit'])).toBe('Ankit is typing…');
    expect(typingLabel(['Ankit', 'Kedar'])).toBe('Ankit and Kedar are typing…');
    expect(typingLabel(['A', 'B', 'C'])).toBe('Several people are typing…');
  });

  it('formats message times', () => {
    const now = new Date(2026, 11, 15, 18, 0);
    expect(formatMessageTime(new Date(2026, 11, 15, 9, 5).toISOString(), now)).toBe('09:05');
    expect(formatMessageTime(new Date(2026, 11, 12, 21, 30).toISOString(), now)).toBe('12 Dec, 21:30');
  });
});
