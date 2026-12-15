/** Only in-app paths may be used as a post-sign-in destination (never a URL from outside). */
export function safeNext(next: unknown): string | null {
  return typeof next === 'string' && /^\/join\/[0-9A-Za-z-]{1,20}$/.test(next) ? next : null;
}
