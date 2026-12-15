/**
 * Real-time connection to the TripLedger API (`/ws`). Messages are always sent over REST; this socket only
 * delivers changes. Delivery is best effort, so every (re)subscription carries the last change counter (`rev`)
 * the app has seen and the server replays what was missed.
 *
 * Protocol: see backend ChatSocket. The first frame must be `auth`; the token is never put in the URL, where it
 * could end up in proxy logs.
 */

export type ConnectionStatus = 'idle' | 'connecting' | 'online' | 'offline';

/** Server → client frame. Only `type` is guaranteed; consumers validate the rest. */
export interface ServerEvent {
  type: string;
  groupId?: string;
  [key: string]: unknown;
}

/** The subset of the WebSocket API we use, so tests can supply a fake. */
export interface SocketLike {
  onopen: (() => void) | null;
  onmessage: ((e: { data: unknown }) => void) | null;
  onclose: ((e: { code: number; reason?: string }) => void) | null;
  onerror: ((e: unknown) => void) | null;
  send(data: string): void;
  close(code?: number, reason?: string): void;
}

export interface RealtimeOptions {
  url: string;
  getAccessToken: () => Promise<string | null>;
  /** Called when the server says the token is invalid or expired; null means the session is over. */
  refreshAccessToken: () => Promise<string | null>;
  onEvent: (event: ServerEvent) => void;
  onStatus?: (status: ConnectionStatus) => void;
  createSocket?: (url: string) => SocketLike;
  random?: () => number;
  pingIntervalMs?: number;
  pongTimeoutMs?: number;
  maxBackoffMs?: number;
}

export const CLOSE_UNAUTHENTICATED = 4401;
export const CLOSE_TOKEN_EXPIRED = 4403;

/** Returns the rev to resume from, or undefined to start from "now". */
export type ResumeFrom = () => number | undefined;

export function createRealtimeClient(opts: RealtimeOptions) {
  const createSocket = opts.createSocket ?? ((url: string) => new WebSocket(url) as unknown as SocketLike);
  const random = opts.random ?? Math.random;
  const pingIntervalMs = opts.pingIntervalMs ?? 25_000;
  const pongTimeoutMs = opts.pongTimeoutMs ?? 10_000;
  const maxBackoffMs = opts.maxBackoffMs ?? 30_000;

  const subscriptions = new Map<string, ResumeFrom>();
  let socket: SocketLike | null = null;
  let status: ConnectionStatus = 'idle';
  let wanted = false;
  let attempt = 0;
  let reconnectTimer: ReturnType<typeof setTimeout> | null = null;
  let pingTimer: ReturnType<typeof setInterval> | null = null;
  let pongTimer: ReturnType<typeof setTimeout> | null = null;
  let ready = false;
  let refreshOnNextConnect = false;

  function setStatus(next: ConnectionStatus) {
    if (status !== next) {
      status = next;
      opts.onStatus?.(next);
    }
  }

  function send(frame: Record<string, unknown>) {
    if (socket && ready) socket.send(JSON.stringify(frame));
  }

  function subscribeFrame(groupId: string, resume: ResumeFrom) {
    const afterRev = resume();
    return afterRev === undefined ? { type: 'subscribe', groupId } : { type: 'subscribe', groupId, afterRev };
  }

  function clearTimers() {
    if (pingTimer) clearInterval(pingTimer);
    if (pongTimer) clearTimeout(pongTimer);
    pingTimer = null;
    pongTimer = null;
  }

  async function connect() {
    if (!wanted || socket) return;
    setStatus('connecting');
    let token = refreshOnNextConnect ? await opts.refreshAccessToken() : await opts.getAccessToken();
    refreshOnNextConnect = false;
    if (!token) token = await opts.refreshAccessToken();
    if (!wanted || socket) return;
    if (!token) {
      // Signed out (or the server is unreachable and the token is gone): try again later.
      scheduleReconnect();
      return;
    }
    const ws = createSocket(opts.url);
    socket = ws;
    ready = false;
    ws.onopen = () => ws.send(JSON.stringify({ type: 'auth', token }));
    ws.onmessage = (e) => handleFrame(ws, e.data);
    ws.onerror = () => {
      // onclose follows and handles reconnection.
    };
    ws.onclose = (e) => {
      if (socket !== ws) return;
      socket = null;
      ready = false;
      clearTimers();
      if (e.code === CLOSE_UNAUTHENTICATED || e.code === CLOSE_TOKEN_EXPIRED) refreshOnNextConnect = true;
      if (wanted) {
        setStatus('offline');
        scheduleReconnect();
      } else {
        setStatus('idle');
      }
    };
  }

  function handleFrame(ws: SocketLike, data: unknown) {
    if (socket !== ws || typeof data !== 'string') return;
    let event: ServerEvent;
    try {
      event = JSON.parse(data) as ServerEvent;
    } catch {
      return;
    }
    switch (event.type) {
      case 'ready':
        if (!ready) {
          ready = true;
          attempt = 0;
          setStatus('online');
          for (const [groupId, resume] of subscriptions) send(subscribeFrame(groupId, resume));
          startHeartbeat();
        }
        break;
      case 'pong':
        if (pongTimer) clearTimeout(pongTimer);
        pongTimer = null;
        return;
      case 'auth.expired':
        refreshOnNextConnect = true;
        break;
    }
    opts.onEvent(event);
  }

  function startHeartbeat() {
    clearTimers();
    pingTimer = setInterval(() => {
      send({ type: 'ping' });
      if (!pongTimer) {
        // No answer: the connection is dead even if the OS has not noticed yet (common on mobile networks).
        pongTimer = setTimeout(() => socket?.close(), pongTimeoutMs);
      }
    }, pingIntervalMs);
  }

  function scheduleReconnect() {
    if (reconnectTimer || !wanted) return;
    // Exponential backoff with jitter, so a server restart does not get every phone back at the same instant.
    const base = Math.min(maxBackoffMs, 1000 * 2 ** attempt);
    const delay = Math.round(base / 2 + (random() * base) / 2);
    attempt += 1;
    reconnectTimer = setTimeout(() => {
      reconnectTimer = null;
      void connect();
    }, delay);
  }

  return {
    /** Connects (and keeps reconnecting) until {@link stop}. */
    start() {
      wanted = true;
      if (reconnectTimer) {
        clearTimeout(reconnectTimer);
        reconnectTimer = null;
      }
      attempt = 0;
      void connect();
    },

    stop() {
      wanted = false;
      if (reconnectTimer) clearTimeout(reconnectTimer);
      reconnectTimer = null;
      clearTimers();
      const ws = socket;
      socket = null;
      ready = false;
      ws?.close(1000, 'bye');
      setStatus('idle');
    },

    /** Keeps the group subscribed across reconnects; {@code resume} is read each time it is (re)sent. */
    subscribe(groupId: string, resume: ResumeFrom) {
      subscriptions.set(groupId, resume);
      send(subscribeFrame(groupId, resume));
    },

    /** Asks the server again for everything after the current resume point. */
    resync(groupId: string) {
      const resume = subscriptions.get(groupId);
      if (resume) send(subscribeFrame(groupId, resume));
    },

    unsubscribe(groupId: string) {
      if (subscriptions.delete(groupId)) send({ type: 'unsubscribe', groupId });
    },

    /** The app refreshed its access token: extend this connection's authorization. */
    reauthenticate(token: string) {
      if (socket && ready) socket.send(JSON.stringify({ type: 'auth', token }));
    },

    typing(groupId: string) {
      send({ type: 'typing', groupId });
    },

    get status() {
      return status;
    },

    isSubscribed: (groupId: string) => subscriptions.has(groupId),
  };
}

export type RealtimeClient = ReturnType<typeof createRealtimeClient>;

/** `http://host:8080` → `ws://host:8080/ws`. */
export function realtimeUrl(apiUrl: string): string {
  return `${apiUrl.replace(/^http/, 'ws')}/ws`;
}
