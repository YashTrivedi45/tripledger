import type { z } from 'zod';

import { ApiError, ProblemSchema } from './errors';

export interface RequestOptions<T> {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  /** Runtime validation of the response body; the API is never trusted blindly. */
  schema: z.ZodType<T>;
  /** Required by the API for financial mutations; generate once per user action and reuse on retry. */
  idempotencyKey?: string;
  headers?: Record<string, string>;
  timeoutMs?: number;
  signal?: AbortSignal;
  /** Set false for endpoints that must not carry or refresh the access token (sign-in, refresh). */
  auth?: boolean;
}

export interface ApiClientConfig {
  baseUrl: string;
  /** Returns the current access token, if signed in. */
  getAccessToken?: () => Promise<string | null>;
  /**
   * Called when a request with a token gets 401 (the access token expired). Returns a fresh token, or null if
   * the session is over. The request is retried once with the new token.
   */
  refreshAccessToken?: () => Promise<string | null>;
  fetchImpl?: typeof fetch;
}

const DEFAULT_TIMEOUT_MS = 15_000;

export function createApiClient(config: ApiClientConfig) {
  const doFetch = config.fetchImpl ?? fetch;

  async function request<T>(path: string, opts: RequestOptions<T>): Promise<T> {
    const useAuth = opts.auth !== false;
    const token = useAuth ? await config.getAccessToken?.() : null;
    try {
      return await send(path, opts, token ?? null);
    } catch (e) {
      if (
        token &&
        config.refreshAccessToken &&
        e instanceof ApiError &&
        e.kind === 'http' &&
        e.status === 401
      ) {
        const fresh = await config.refreshAccessToken();
        if (fresh) return send(path, opts, fresh);
      }
      throw e;
    }
  }

  async function send<T>(path: string, opts: RequestOptions<T>, token: string | null): Promise<T> {
    const controller = new AbortController();
    const timeout = setTimeout(() => controller.abort(), opts.timeoutMs ?? DEFAULT_TIMEOUT_MS);
    opts.signal?.addEventListener('abort', () => controller.abort());

    const headers: Record<string, string> = { Accept: 'application/json', ...opts.headers };
    if (opts.body !== undefined) headers['Content-Type'] = 'application/json';
    if (opts.idempotencyKey) headers['Idempotency-Key'] = opts.idempotencyKey;
    if (token) headers.Authorization = `Bearer ${token}`;

    let response: Response;
    try {
      response = await doFetch(`${config.baseUrl}/api/v1${path}`, {
        method: opts.method ?? 'GET',
        headers,
        body: opts.body === undefined ? undefined : JSON.stringify(opts.body),
        signal: controller.signal,
      });
    } catch (e) {
      const aborted = controller.signal.aborted && !opts.signal?.aborted;
      throw new ApiError(aborted ? 'timeout' : 'network', e instanceof Error ? e.message : String(e));
    } finally {
      clearTimeout(timeout);
    }

    const text = await response.text();
    const json = parseJson(text);

    if (!response.ok) {
      const problem = ProblemSchema.safeParse(json);
      throw new ApiError('http', `HTTP ${response.status}`, {
        status: response.status,
        problem: problem.success ? problem.data : undefined,
      });
    }

    const parsed = opts.schema.safeParse(json);
    if (!parsed.success) {
      throw new ApiError('invalid-response', `Unexpected response for ${path}: ${parsed.error.message}`, {
        status: response.status,
      });
    }
    return parsed.data;
  }

  return { request };
}

function parseJson(text: string): unknown {
  if (!text) return undefined;
  try {
    return JSON.parse(text);
  } catch {
    return undefined;
  }
}

export type ApiClient = ReturnType<typeof createApiClient>;
