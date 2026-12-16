package app.tripledger.finance.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

public interface SettlementRepository {

    /** Another request stored this version first. */
    class DuplicateVersionException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    SettlementPlan insert(SettlementPlan plan);

    Optional<SettlementPlan> latest(ObjectId groupId);

    Optional<SettlementPlan> findById(ObjectId groupId, ObjectId id);

    List<SettlementPlan> history(ObjectId groupId, int limit);

    void setStatus(ObjectId groupId, ObjectId id, String status);

    void publish(ObjectId groupId, ObjectId id, ObjectId byMemberId, Instant at);

    /** Groups whose plan is shared and not yet complete (for reminders). */
    List<ObjectId> groupsWithPublishedPlans(int limit);
}
