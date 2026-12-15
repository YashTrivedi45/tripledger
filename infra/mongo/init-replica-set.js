// Used as the docker-compose healthcheck: initiates the single-node replica set on first run
// (idempotent) and exits non-zero until this node is a writable PRIMARY.
try {
  rs.status();
} catch (e) {
  rs.initiate({ _id: "rs0", members: [{ _id: 0, host: "localhost:27017" }] });
}
if (!db.hello().isWritablePrimary) {
  quit(1);
}
