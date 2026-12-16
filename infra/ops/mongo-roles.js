// Least-privilege MongoDB roles for TripLedger (self-managed MongoDB; for Atlas see docs/deploy/ATLAS.md, which
// creates the same roles with the Atlas CLI). Run once as a user administrator; it is idempotent:
//   mongosh "$ADMIN_URI" --quiet --eval "const DB_NAME='tripledger'" infra/ops/mongo-roles.js
//
// tripledgerApi: what the API needs and nothing more. It can read, insert and update every collection, but it can
// delete documents ONLY in the collections that hold personal or throwaway data, and it can never drop a collection
// or the database. So even a compromised API cannot delete the ledger, expenses, payments, settlements or the audit
// log: "financial records must never be silently overwritten or deleted" is enforced by the database too.
// (TTL indexes expire idempotency keys, refresh tokens and old notifications server-side, without this privilege.)
/* global db, print */
const name = typeof DB_NAME !== 'undefined' ? DB_NAME : 'tripledger';
const target = db.getSiblingDB(name);

// Only these collections may have documents removed by the API, and why:
const DELETABLE = {
  devices: 'push tokens: unregistering a phone, account deletion',
  notifications: 'in-app notification feed: account deletion',
  member_upi_ids: 'a contact detail (group-level UPI ID), not a financial record',
  idempotency_keys: 'a request that failed is forgotten so the client can retry with the same key',
};

const privileges = [
  {
    resource: { db: name, collection: '' },
    actions: ['find', 'insert', 'update', 'createIndex', 'listIndexes', 'createCollection', 'collStats', 'dbStats'],
  },
  { resource: { db: name, collection: '' }, actions: ['listCollections'] },
  ...Object.keys(DELETABLE).map((collection) => ({ resource: { db: name, collection }, actions: ['remove'] })),
];

function upsertRole(role, privs, roles) {
  if (target.getRole(role)) {
    target.updateRole(role, { privileges: privs, roles });
    print(`updated role ${role}`);
  } else {
    target.createRole({ role, privileges: privs, roles });
    print(`created role ${role}`);
  }
}

upsertRole('tripledgerApi', privileges, []);

// For support and analytics: read-only, no personal-data-free guarantee (users and chats are readable), so grant it
// sparingly and audit who holds it.
upsertRole('tripledgerReadOnly', [{ resource: { db: name, collection: '' }, actions: ['find', 'listCollections', 'listIndexes'] }], []);

print('Deletable by the API: ' + Object.entries(DELETABLE).map(([c, why]) => `${c} (${why})`).join('; '));
print('Create users with, e.g.:');
print(`  db.getSiblingDB('${name}').createUser({user: 'tripledger-api', pwd: passwordPrompt(), roles: ['tripledgerApi']})`);
print(`  db.getSiblingDB('admin').createUser({user: 'tripledger-backup', pwd: passwordPrompt(), roles: ['backup']})`);
