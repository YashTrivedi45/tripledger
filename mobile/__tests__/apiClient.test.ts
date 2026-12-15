import { z } from 'zod';

import { createApiClient } from '@/api/client';
import { ApiError } from '@/api/errors';

const Schema = z.object({ ok: z.boolean() });

function jsonResponse(status: number, body: unknown, contentType = 'application/json') {
  return new Response(JSON.stringify(body), { status, headers: { 'Content-Type': contentType } });
}

describe('api client', () => {
  it('prefixes /api/v1, sends auth + idempotency headers and validates the response', async () => {
    const fetchImpl = jest.fn().mockResolvedValue(jsonResponse(200, { ok: true }));
    const client = createApiClient({
      baseUrl: 'http://api.test',
      fetchImpl,
      getAccessToken: async () => 'token-123',
    });

    const result = await client.request('/groups', {
      method: 'POST',
      body: { name: 'Udaipur' },
      idempotencyKey: 'key-1',
      schema: Schema,
    });

    expect(result).toEqual({ ok: true });
    const [url, init] = fetchImpl.mock.calls[0];
    expect(url).toBe('http://api.test/api/v1/groups');
    expect(init.headers).toMatchObject({
      Authorization: 'Bearer token-123',
      'Idempotency-Key': 'key-1',
      'Content-Type': 'application/json',
    });
    expect(init.body).toBe(JSON.stringify({ name: 'Udaipur' }));
  });

  it('turns problem+json into an ApiError with a user-facing message', async () => {
    const fetchImpl = jest
      .fn()
      .mockResolvedValue(
        jsonResponse(
          409,
          { code: 'conflict', status: 409, detail: 'Expense already confirmed' },
          'application/problem+json',
        ),
      );
    const client = createApiClient({ baseUrl: 'http://api.test', fetchImpl });

    const error = await client.request('/x', { schema: Schema }).catch((e: unknown) => e);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ kind: 'http', status: 409, code: 'conflict' });
    expect((error as ApiError).userMessage).toBe('Expense already confirmed');
  });

  it('reports network failures as offline', async () => {
    const fetchImpl = jest.fn().mockRejectedValue(new TypeError('Network request failed'));
    const client = createApiClient({ baseUrl: 'http://api.test', fetchImpl });

    const error = (await client.request('/x', { schema: Schema }).catch((e: unknown) => e)) as ApiError;
    expect(error.kind).toBe('network');
    expect(error.userMessage).toMatch(/offline/);
  });

  it('rejects responses that do not match the schema', async () => {
    const fetchImpl = jest.fn().mockResolvedValue(jsonResponse(200, { ok: 'yes' }));
    const client = createApiClient({ baseUrl: 'http://api.test', fetchImpl });

    await expect(client.request('/x', { schema: Schema })).rejects.toMatchObject({
      kind: 'invalid-response',
    });
  });
});
