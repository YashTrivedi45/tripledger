package app.tripledger.group.application;

import app.tripledger.platform.mongo.MongoTransactional;
import jakarta.enterprise.context.ApplicationScoped;
import org.bson.types.ObjectId;

/**
 * The per-group ledger sequence (docs/ARCHITECTURE.md §3.4). The finance module takes the next number for every
 * journal inside its posting transaction. Because every posting increments the same group document, postings in one
 * group are serialized: two concurrent confirmations conflict and one is retried. It also tells the group module that
 * money has been recorded (the currency is then locked).
 */
@ApplicationScoped
public class GroupLedgerSequence {

    private final GroupRepository groups;

    GroupLedgerSequence(GroupRepository groups) {
        this.groups = groups;
    }

    /** Must be called inside the posting transaction. */
    @MongoTransactional
    public long next(ObjectId groupId) {
        return groups.nextLedgerSeq(groupId);
    }
}
