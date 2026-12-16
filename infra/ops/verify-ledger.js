// Database-level ledger check, independent of the application code. Used by the restore drill and runnable by an
// operator at any time (read-only):
//   mongosh "$MONGODB_URI" --quiet infra/ops/verify-ledger.js
// For every group with a ledger it checks that
//   1. every journal balances (Σ debit = Σ credit), using exact decimal arithmetic,
//   2. journal sequence numbers run 1..N with no gaps or repeats,
//   3. the balance projection equals the journals: each member's balance = Σ(credit − debit) of their lines and
//      the fund = Σ(debit − credit) of FUND lines,
//   4. Σ member balances = fund cash.
// Exits with status 1 if any group fails.
/* global db, NumberDecimal, quit, print */
const dbName = typeof DB_NAME !== 'undefined' ? DB_NAME : db.getName();
const d = db.getSiblingDB(dbName);
const ZERO = NumberDecimal('0');
const dec = (x) => (x === undefined || x === null ? ZERO : x);
const eq = (a, b) => d.getCollection('finance_balances').aggregate([{ $limit: 1 }, { $project: { r: { $eq: [a, b] } } }]).next().r;

let groups = 0;
let failed = 0;

const unbalanced = d.financial_ledger
  .aggregate([
    { $project: { groupId: 1, seq: 1, dr: { $sum: '$lines.debit' }, cr: { $sum: '$lines.credit' } } },
    { $match: { $expr: { $ne: ['$dr', '$cr'] } } },
    { $limit: 20 },
  ])
  .toArray();
unbalanced.forEach((j) => print(`UNBALANCED journal group=${j.groupId} seq=${j.seq} debit=${j.dr} credit=${j.cr}`));
failed += unbalanced.length;

d.finance_balances.find().forEach((proj) => {
  groups++;
  const gid = proj._id;
  const problems = [];

  const seqs = d.financial_ledger
    .aggregate([{ $match: { groupId: gid } }, { $group: { _id: null, n: { $sum: 1 }, min: { $min: '$seq' }, max: { $max: '$seq' }, distinct: { $addToSet: '$seq' } } }])
    .toArray()[0];
  if (seqs && (Number(seqs.min) !== 1 || Number(seqs.max) !== seqs.n || seqs.distinct.length !== seqs.n)) {
    problems.push(`sequence not 1..N (n=${seqs.n}, min=${seqs.min}, max=${seqs.max}, distinct=${seqs.distinct.length})`);
  }

  const fromJournals = {};
  let fund = ZERO;
  d.financial_ledger
    .aggregate([
      { $match: { groupId: gid } },
      { $unwind: '$lines' },
      {
        $group: {
          _id: { account: '$lines.account', memberId: '$lines.memberId' },
          credit: { $sum: '$lines.credit' },
          debit: { $sum: '$lines.debit' },
        },
      },
    ])
    .forEach((r) => {
      if (r._id.account === 'FUND') fund = d.finance_balances.aggregate([{ $limit: 1 }, { $project: { v: { $subtract: [r.debit, r.credit] } } }]).next().v;
      else fromJournals[String(r._id.memberId)] = { credit: r.credit, debit: r.debit };
    });

  if (!eq(dec(proj.fund), fund)) problems.push(`fund projection ${proj.fund} != journals ${fund}`);

  const members = proj.members || {};
  const ids = new Set([...Object.keys(members), ...Object.keys(fromJournals)]);
  let memberSum = ZERO;
  for (const id of ids) {
    const j = fromJournals[id] || { credit: ZERO, debit: ZERO };
    const expected = d.finance_balances.aggregate([{ $limit: 1 }, { $project: { v: { $subtract: [j.credit, j.debit] } } }]).next().v;
    if (!eq(dec(members[id]), expected)) problems.push(`member ${id}: projection ${members[id]} != journals ${expected}`);
    memberSum = d.finance_balances.aggregate([{ $limit: 1 }, { $project: { v: { $add: [memberSum, dec(members[id])] } } }]).next().v;
  }
  if (!eq(memberSum, dec(proj.fund))) problems.push(`Σ members ${memberSum} != fund ${proj.fund}`);

  if (problems.length) {
    failed++;
    print(`FAIL group ${gid}:\n  - ${problems.join('\n  - ')}`);
  }
});

print(`verify-ledger: ${groups} group(s) checked in ${dbName}, ${failed} problem(s)`);
if (failed > 0) quit(1);
