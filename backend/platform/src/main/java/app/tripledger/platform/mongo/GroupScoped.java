package app.tripledger.platform.mongo;

import org.bson.types.ObjectId;

/**
 * A {@link MongoTransactional} method argument that names the group the transaction writes to. Transactions for the
 * same group take turns on this instance (see {@link GroupWriteLocks}): every money change in a group takes the
 * group's ledger sequence, so running them side by side only makes them abort each other.
 */
public interface GroupScoped {
    ObjectId groupId();
}
