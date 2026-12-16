/** Where a notification leads when tapped (in the feed or from the phone's notification tray). */
const ID = /^[A-Za-z0-9_-]{1,64}$/;

export function notificationHref(data: Record<string, unknown> | null | undefined): string | null {
  if (!data) return null;
  const groupId = typeof data.groupId === 'string' && ID.test(data.groupId) ? data.groupId : null;
  if (!groupId) return null;
  const id = typeof data.id === 'string' && ID.test(data.id) ? data.id : null;
  const g = `/groups/${groupId}`;
  switch (data.screen) {
    case 'settle':
      return `${g}/settle`;
    case 'fund':
      return `${g}/fund`;
    case 'chat':
      return `${g}/chat`;
    case 'export':
      return `${g}/export`;
    case 'dashboard':
      return `${g}/dashboard`;
    case 'expense':
      return id ? `${g}/expenses/${id}` : `${g}/expenses`;
    default:
      return g;
  }
}
