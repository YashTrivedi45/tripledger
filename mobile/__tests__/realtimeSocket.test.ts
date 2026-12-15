import { createRealtimeClient, realtimeUrl, type ServerEvent, type SocketLike } from '@/realtime/socket';

class FakeSocket implements SocketLike {
  onopen: (() => void) | null = null;
  onmessage: ((e: { data: unknown }) => void) | null = null;
  onclose: ((e: { code: number; reason?: string }) => void) | null = null;
  onerror: ((e: unknown) => void) | null = null;
  sent: Record<string, unknown>[] = [];
  closed = false;
  send(data: string) {
    this.sent.push(JSON.parse(data) as Record<string, unknown>);
  }
  close() {
    this.closed = true;
  }
  // Test helpers
  serverSends(frame: Record<string, unknown>) {
    this.onmessage?.({ data: JSON.stringify(frame) });
  }
  serverCloses(code: number) {
    this.onclose?.({ code });
  }
}

const flush = () => new Promise((r) => jest.requireActual<typeof globalThis>('timers').setImmediate(r));

function setup(over: { token?: string | null; refreshed?: string | null } = {}) {
  const sockets: FakeSocket[] = [];
  const events: ServerEvent[] = [];
  const statuses: string[] = [];
  const getAccessToken = jest.fn(async () => (over.token === undefined ? 'at-1' : over.token));
  const refreshAccessToken = jest.fn(async () => (over.refreshed === undefined ? 'at-2' : over.refreshed));
  const client = createRealtimeClient({
    url: 'ws://api.test/ws',
    getAccessToken,
    refreshAccessToken,
    onEvent: (e) => events.push(e),
    onStatus: (s) => statuses.push(s),
    createSocket: () => {
      const s = new FakeSocket();
      sockets.push(s);
      return s;
    },
    random: () => 0.5,
    pingIntervalMs: 1000,
    pongTimeoutMs: 500,
  });
  return { client, sockets, events, statuses, getAccessToken, refreshAccessToken };
}

async function connectAndReady(t: ReturnType<typeof setup>, index = 0) {
  await flush();
  const s = t.sockets[index]!;
  s.onopen?.();
  s.serverSends({ type: 'ready', userId: 'u1' });
  return s;
}

describe('realtime client', () => {
  beforeEach(() => jest.useFakeTimers({ doNotFake: ['setImmediate'] }));
  afterEach(() => jest.useRealTimers());

  it('authenticates with the first frame, never in the URL', async () => {
    const t = setup();
    t.client.start();
    await flush();
    expect(t.sockets).toHaveLength(1);
    t.sockets[0]!.onopen?.();
    expect(t.sockets[0]!.sent[0]).toEqual({ type: 'auth', token: 'at-1' });
  });

  it('subscribes after ready and resumes from the latest rev after reconnecting', async () => {
    const t = setup();
    let rev: number | undefined;
    t.client.subscribe('g1', () => rev);
    t.client.start();
    const first = await connectAndReady(t);
    expect(first.sent[1]).toEqual({ type: 'subscribe', groupId: 'g1' });
    expect(t.statuses).toContain('online');

    rev = 42;
    first.serverCloses(1006);
    expect(t.statuses.at(-1)).toBe('offline');
    jest.advanceTimersByTime(1000); // first backoff: 500..1000ms
    const second = await connectAndReady(t, 1);
    expect(second.sent).toContainEqual({ type: 'subscribe', groupId: 'g1', afterRev: 42 });
  });

  it('backs off exponentially, capped', async () => {
    const t = setup();
    t.client.start();
    await flush();
    for (let i = 0; i < 4; i++) {
      t.sockets[i]!.serverCloses(1006);
      const expected = Math.min(30_000, 1000 * 2 ** i) * 0.75; // jitter: random 0.5 → 3/4 of base
      jest.advanceTimersByTime(expected - 1);
      await flush();
      expect(t.sockets).toHaveLength(i + 1);
      jest.advanceTimersByTime(1);
      await flush();
      expect(t.sockets).toHaveLength(i + 2);
    }
  });

  it('refreshes the token when the server rejects it', async () => {
    const t = setup();
    t.client.start();
    await flush();
    t.sockets[0]!.serverCloses(4403);
    jest.advanceTimersByTime(1000);
    await flush();
    expect(t.refreshAccessToken).toHaveBeenCalled();
    t.sockets[1]!.onopen?.();
    expect(t.sockets[1]!.sent[0]).toEqual({ type: 'auth', token: 'at-2' });
  });

  it('closes a silent connection when pongs stop', async () => {
    const t = setup();
    t.client.start();
    const s = await connectAndReady(t);
    jest.advanceTimersByTime(1000);
    expect(s.sent).toContainEqual({ type: 'ping' });
    s.serverSends({ type: 'pong' });
    jest.advanceTimersByTime(1000);
    jest.advanceTimersByTime(500);
    expect(s.closed).toBe(true);
    expect(t.events.map((e) => e.type)).not.toContain('pong');
  });

  it('stops cleanly without reconnecting', async () => {
    const t = setup();
    t.client.start();
    const s = await connectAndReady(t);
    t.client.stop();
    expect(s.closed).toBe(true);
    s.serverCloses(1000);
    jest.advanceTimersByTime(60_000);
    await flush();
    expect(t.sockets).toHaveLength(1);
    expect(t.statuses.at(-1)).toBe('idle');
  });

  it('passes events through and re-authenticates on token refresh', async () => {
    const t = setup();
    t.client.start();
    const s = await connectAndReady(t);
    s.serverSends({ type: 'message.created', groupId: 'g1', message: {} });
    expect(t.events.map((e) => e.type)).toEqual(['ready', 'message.created']);
    t.client.reauthenticate('at-9');
    expect(s.sent.at(-1)).toEqual({ type: 'auth', token: 'at-9' });
  });

  it('builds the socket URL from the API URL', () => {
    expect(realtimeUrl('https://api.tripledger.app')).toBe('wss://api.tripledger.app/ws');
    expect(realtimeUrl('http://192.168.1.10:8080')).toBe('ws://192.168.1.10:8080/ws');
  });
});
