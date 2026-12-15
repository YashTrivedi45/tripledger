package app.tripledger.group.application;

import java.util.Optional;
import org.bson.types.ObjectId;

/**
 * Extension point: other modules can veto removing a member. The finance module implements this (Phase 5) to block
 * removal while the member's balance is not zero (docs/ARCHITECTURE.md §2, Q6).
 */
public interface MemberRemovalGuard {

    /** Returns a user-facing reason if the member must not be removed. */
    Optional<String> vetoRemoval(ObjectId groupId, ObjectId memberId);
}
