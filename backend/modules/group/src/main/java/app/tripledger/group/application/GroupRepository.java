package app.tripledger.group.application;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for groups. */
public interface GroupRepository {

    Group insert(Group group);

    Optional<Group> findById(ObjectId id);

    List<Group> findByIds(Collection<ObjectId> ids);

    /** Replaces the group if its stored version equals {@code group.version()}; returns the saved group. */
    Optional<Group> updateIfVersion(Group group);

    /** Atomically increments and returns the group's member sequence (used for deterministic join order). */
    int nextJoinOrder(ObjectId groupId);

    /** Atomically increments and returns the group's ledger sequence (one step per posted journal). */
    long nextLedgerSeq(ObjectId groupId);

    void adjustMemberCount(ObjectId groupId, int delta);
}
