// TripLedger load test (k6): one 100-member trip under concurrent use, then settlement for all 100 members.
//
//   k6 run -e BASE_URL=http://localhost:8080 loadtest/trip-load.js
//
// Run it against a staging or local stack only, never production: it creates users, a group and ledger entries.
// The API must trust the load generator as a proxy (TRUSTED_PROXIES) so each virtual user gets its own client IP
// through X-Forwarded-For; otherwise the per-IP sign-up limit stops the setup.
import http from 'k6/http';
import { check, fail } from 'k6';
import { Counter, Trend } from 'k6/metrics';

const BASE = `${__ENV.BASE_URL || 'http://localhost:8080'}/api/v1`;
const MEMBERS = Number(__ENV.MEMBERS || 100);
const RUN = `${Date.now()}`;

const posted = new Counter('expenses_posted');
const settlementTime = new Trend('settlement_generate_ms', true);

export const options = {
  scenarios: {
    // Members recording and confirming expenses at the same time.
    // Default: 4 people adding expenses non-stop in one trip, far above a real trip's pace. WRITERS=10 is the stress run.
    writers: { executor: 'constant-vus', exec: 'writer', vus: Number(__ENV.WRITERS || 4), duration: __ENV.DURATION || '60s' },
    // Members opening balances, the expense register and the dashboard.
    readers: { executor: 'constant-vus', exec: 'reader', vus: Number(__ENV.READERS || 20), duration: __ENV.DURATION || '60s' },
  },
  thresholds: {
    http_req_failed: ['rate<0.01'],
    'http_req_duration{kind:write}': ['p(95)<800'],
    'http_req_duration{name:balances}': ['p(95)<500'],
    'http_req_duration{name:group dashboard}': ['p(95)<1500'],
    // The register returns up to 500 expenses with every share: large for a 100-member trip (follow-up: cursor).
    'http_req_duration{name:expense register}': ['p(95)<3000'],
    settlement_generate_ms: ['p(95)<500'],
    checks: ['rate>0.99'],
  },
};

let ipSeq = 0;
function headers(token, extra = {}) {
  // A distinct documentation-range address per call site keeps the per-IP limits realistic.
  const ip = `198.51.100.${(ipSeq++ % 250) + 1}`;
  return Object.assign(
    { 'Content-Type': 'application/json', 'X-Forwarded-For': ip },
    token ? { Authorization: `Bearer ${token}` } : {},
    extra,
  );
}

function post(path, body, token, tags, extra) {
  return http.post(`${BASE}${path}`, JSON.stringify(body), { headers: headers(token, extra), tags });
}

function get(path, token, tags) {
  return http.get(`${BASE}${path}`, { headers: headers(token), tags });
}

export function setup() {
  const reg = post('/auth/register', {
    email: `load-admin-${RUN}@example.test`,
    password: `load-test-${RUN}`,
    displayName: 'Load Admin',
  });
  if (reg.status !== 201 && reg.status !== 200) fail(`register: ${reg.status} ${reg.body}`);
  const token = reg.json('accessToken');

  const group = post('/groups', { name: `Load trip ${RUN}`, currency: 'INR', fundEnabled: false }, token);
  if (group.status !== 201) fail(`create group: ${group.status} ${group.body}`);
  const groupId = group.json('id');

  // Everyone else joins as people without the app (placeholders), in batches of 50.
  for (let n = 1; n < MEMBERS; n += 50) {
    const batch = [];
    for (let i = n; i < Math.min(n + 50, MEMBERS); i++) batch.push({ displayName: `Member ${String(i).padStart(3, '0')}` });
    const r = post(`/groups/${groupId}/members`, { members: batch }, token);
    if (r.status !== 201 && r.status !== 200) fail(`add members: ${r.status} ${r.body}`);
  }
  const members = get(`/groups/${groupId}/members`, token).json().map((m) => m.id);
  if (members.length !== MEMBERS) fail(`expected ${MEMBERS} members, got ${members.length}`);
  return { token, groupId, members };
}

function randomAmount() {
  // 10.00 to 9,999.99 with paise, so equal splits across 100 people leave remainders to distribute.
  return (Math.floor(Math.random() * 999_000) / 100 + 10).toFixed(2);
}

export function writer({ token, groupId, members }) {
  const payer = members[Math.floor(Math.random() * members.length)];
  const ref = `load-${RUN}-${__VU}-${__ITER}`;
  const r = post(
    `/groups/${groupId}/expenses`,
    {
      clientRef: ref,
      fundingSources: [{ type: 'MEMBER', memberId: payer }],
      amount: randomAmount(),
      category: 'FOOD',
      description: `Load ${ref}`,
      expenseDate: new Date().toISOString().slice(0, 10),
      splitType: 'EQUAL',
    },
    token,
    { kind: 'write', name: 'create expense' },
    { 'Idempotency-Key': ref },
  );
  if (!check(r, { 'expense created': (x) => x.status === 201 || x.status === 200 })) return;
  if (r.json('status') === 'PROPOSED') {
    const c = post(`/groups/${groupId}/expenses/${r.json('id')}/confirm`, {}, token, { kind: 'write', name: 'confirm expense' });
    if (!check(c, { 'expense confirmed': (x) => x.status === 200 && x.json('status') === 'CONFIRMED' })) return;
  }
  posted.add(1);
}

export function reader({ token, groupId }) {
  const which = __ITER % 3;
  const r =
    which === 0
      ? get(`/groups/${groupId}/balances`, token, { kind: 'read', name: 'balances' })
      : which === 1
        ? get(`/groups/${groupId}/expenses`, token, { kind: 'read', name: 'expense register' })
        : get(`/groups/${groupId}/dashboard`, token, { kind: 'read', name: 'group dashboard' });
  check(r, { 'read ok': (x) => x.status === 200 });
}

export function teardown({ token, groupId }) {
  // Settlement for all members, several times (each is a fresh plan version from the same balances).
  for (let i = 0; i < 10; i++) {
    const s = post(`/groups/${groupId}/settlements`, {}, token, { kind: 'settlement', name: 'generate settlement' });
    check(s, { 'settlement generated': (x) => x.status === 201 || x.status === 200 });
    settlementTime.add(s.timings.duration);
  }
  // The ledger must still add up after the burst: journals balance and projections match.
  const rec = get(`/groups/${groupId}/reconciliation`, token);
  check(rec, { 'ledger reconciles after load': (x) => x.status === 200 && x.json('ok') === true });
  console.log(`reconciliation: ${rec.body}`);
}
