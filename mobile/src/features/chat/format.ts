import type { Message } from '@/api/chat';

/** One-line preview for the inbox. */
export function messagePreview(m: Message | null, myMemberId?: string): string | null {
  if (!m) return null;
  if (m.deleted) return 'Message deleted';
  const text = (m.text ?? '').replace(/\s+/g, ' ').trim();
  if (m.senderMemberId && m.senderMemberId === myMemberId) return `You: ${text}`;
  return text;
}

/** Names of members currently typing, e.g. "Ankit is typing…" / "Ankit and Kedar are typing…". */
export function typingLabel(names: string[]): string | null {
  if (names.length === 0) return null;
  if (names.length === 1) return `${names[0]} is typing…`;
  if (names.length === 2) return `${names[0]} and ${names[1]} are typing…`;
  return 'Several people are typing…';
}
