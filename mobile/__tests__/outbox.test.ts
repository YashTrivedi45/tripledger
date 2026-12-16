import { ApiError } from '@/api/errors';
import type { ContributionInput, ExpenseInput } from '@/api/finance';
import {
  backoffMs,
  classify,
  createOutbox,
  type OutboxItem,
  type OutboxStorage,
} from '@/features/offline/outbox';

const expense: ExpenseInput = {
  clientRef: 'e-1',
  fundingSources: [{ type: 'MEMBER', memberId: 'm1' }],
  amount: '1200.00',
  category: 'FOOD',
  description: 'Dinner',
  expenseDate: '2026-12-10',
  splitType: 'EQUAL',
};
const contribution: ContributionInput = { clientRef: 'c-1', amount: '5000.00', method: 'UPI' };

function memoryStorage(): OutboxStorage & { data: Map<string, OutboxItem[]> } {
  const data = new Map<string, OutboxItem[]>();
  return {
    data,
    load: async (u) => data.get(u) ?? [],
    save: async (u, items) => void data.set(u, items),
    clear: async (u) => void data.delete(u),
  };
}

const offline = () => new ApiError('network', 'Network request failed');
const http = (status: number, detail = 'Refused') =>
  new ApiError('http', detail, { status, problem: { status, detail } });

function setup(send: jest.Mock) {
  let clock = 1_000_000;
  const storage = memoryStorage();
  const synced: string[] = [];
  const box = createOutbox({ send, storage, onSynced: (g) => synced.push(g), now: () => clock });
  return {
    box,
    storage,
    synced,
    tick: (ms: number) => {
      clock += ms;
    },
  };
}

async function queueBoth(box: ReturnType<typeof createOutbox>) {
  await box.enqueue({
    id: 'e-1',
    kind: 'expense',
    groupId: 'g1',
    idempotencyKey: 'k1',
    input: expense,
    summary: 'Dinner',
  });
  await box.enqueue({
    id: 'c-1',
    kind: 'contribution',
    groupId: 'g2',
    idempotencyKey: 'k2',
    input: contribution,
    summary: '₹5,000.00',
  });
}

describe('financial outbox', () => {
  it('keeps queued items per user across restarts', async () => {
    const { box, storage } = setup(jest.fn());
    await box.start('u1');
    await queueBoth(box);
    box.stop();
    expect(box.store.getState().items).toEqual([]);
    expect(storage.data.get('u1')).toHaveLength(2);

    await box.start('u2');
    expect(box.store.getState().items).toEqual([]);
    await box.start('u1');
    expect(box.store.getState().items.map((i) => i.id)).toEqual(['e-1', 'c-1']);
  });

  it('sends in order with the original idempotency key and removes what was recorded', async () => {
    const send = jest.fn().mockResolvedValue(undefined);
    const { box, storage, synced } = setup(send);
    await box.start('u1');
    await queueBoth(box);
    await box.flush();
    expect(send.mock.calls.map(([i]) => [i.id, i.idempotencyKey, i.input.clientRef])).toEqual([
      ['e-1', 'k1', 'e-1'],
      ['c-1', 'k2', 'c-1'],
    ]);
    expect(box.store.getState().items).toEqual([]);
    expect(storage.data.get('u1')).toEqual([]);
    expect(synced).toEqual(['g1', 'g2']);
  });

  it('stops at the first network error and keeps everything pending', async () => {
    const send = jest.fn().mockRejectedValue(offline());
    const { box } = setup(send);
    await box.start('u1');
    await queueBoth(box);
    await box.flush();
    expect(send).toHaveBeenCalledTimes(1);
    expect(box.store.getState().items.map((i) => [i.status, i.attempts])).toEqual([
      ['pending', 1],
      ['pending', 0],
    ]);
  });

  it('backs off after a server error, then retries with the same key', async () => {
    const send = jest.fn().mockRejectedValueOnce(http(503)).mockResolvedValue(undefined);
    const { box, tick } = setup(send);
    await box.start('u1');
    await box.enqueue({
      id: 'e-1',
      kind: 'expense',
      groupId: 'g1',
      idempotencyKey: 'k1',
      input: expense,
      summary: 'x',
    });
    await box.flush();
    expect(box.store.getState().items[0]).toMatchObject({ status: 'pending', attempts: 1 });

    await box.flush(); // too early
    expect(send).toHaveBeenCalledTimes(1);

    tick(backoffMs(1));
    await box.flush();
    expect(send).toHaveBeenCalledTimes(2);
    expect(send.mock.calls[1][0].idempotencyKey).toBe('k1');
    expect(box.store.getState().items).toEqual([]);
  });

  it('marks a refused item failed with the server message, and lets the user retry or discard it', async () => {
    const send = jest
      .fn()
      .mockRejectedValueOnce(http(422, 'Dinner: the split does not add up'))
      .mockResolvedValue(undefined);
    const { box } = setup(send);
    await box.start('u1');
    await queueBoth(box);
    await box.flush();
    // The refused one waits for the user; the next one still went through.
    expect(box.store.getState().items).toEqual([
      expect.objectContaining({ id: 'e-1', status: 'failed', error: 'Dinner: the split does not add up' }),
    ]);

    await box.flush();
    expect(send).toHaveBeenCalledTimes(2); // failed items are not resent on their own

    await box.retry('e-1');
    expect(send).toHaveBeenCalledTimes(3);
    expect(box.store.getState().items).toEqual([]);

    await box.enqueue({
      id: 'e-2',
      kind: 'expense',
      groupId: 'g1',
      idempotencyKey: 'k3',
      input: expense,
      summary: 'x',
    });
    await box.discard('e-2');
    expect(box.store.getState().items).toEqual([]);
  });

  it('runs one flush at a time', async () => {
    let release!: () => void;
    const send = jest.fn().mockImplementation(() => new Promise<void>((r) => (release = r)));
    const { box } = setup(send);
    await box.start('u1');
    await box.enqueue({
      id: 'e-1',
      kind: 'expense',
      groupId: 'g1',
      idempotencyKey: 'k1',
      input: expense,
      summary: 'x',
    });
    const a = box.flush();
    const b = box.flush();
    expect(a).toBe(b);
    await Promise.resolve();
    release();
    await a;
    expect(send).toHaveBeenCalledTimes(1);
  });

  it('does nothing while signed out, and discards a user queue on request', async () => {
    const send = jest.fn();
    const { box, storage } = setup(send);
    await box.flush();
    expect(send).not.toHaveBeenCalled();
    await box.start('u1');
    await queueBoth(box);
    await box.discardAll('u1');
    expect(box.store.getState().items).toEqual([]);
    expect(storage.data.has('u1')).toBe(false);
  });

  it('classifies failures', () => {
    expect(classify(offline())).toBe('offline');
    expect(classify(new ApiError('timeout', 't'))).toBe('offline');
    expect(classify(new ApiError('invalid-response', 'x'))).toBe('retry-later');
    expect(classify(http(500))).toBe('retry-later');
    expect(classify(http(429))).toBe('retry-later');
    expect(classify(http(409))).toBe('refused');
    expect(classify(http(403))).toBe('refused');
    expect(classify(new Error('bug'))).toBe('refused');
    expect(backoffMs(1)).toBe(5_000);
    expect(backoffMs(20)).toBe(300_000);
  });
});
