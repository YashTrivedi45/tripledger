/**
 * Invite codes are 10 characters of Crockford base32. Mirrors the server's normalization so people can type them
 * loosely ("abcde-12345", O for 0, I/L for 1) or paste a whole link.
 */
const ALPHABET = /^[0-9A-HJKMNP-TV-Z]{10}$/;

export function normalizeInviteCode(input: string): string | null {
  const fromLink = input.trim().match(/join\/([^/?#\s]+)/i)?.[1] ?? input;
  const code = fromLink.toUpperCase().replace(/[\s-]/g, '').replace(/O/g, '0').replace(/[IL]/g, '1');
  return ALPHABET.test(code) ? code : null;
}

export function displayInviteCode(code: string): string {
  return `${code.slice(0, 5)}-${code.slice(5)}`;
}
