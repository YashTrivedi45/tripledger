package app.tripledger.payment.application;

import java.util.Optional;
import org.bson.types.ObjectId;

/** UPI IDs set for a member within one group (e.g. by an admin for someone who has not joined the app). */
public interface UpiIdRepository {

    Optional<String> find(ObjectId groupId, ObjectId memberId);

    /** {@code upiVpa} null removes it. */
    void set(ObjectId groupId, ObjectId memberId, String upiVpa, ObjectId byMemberId);
}
