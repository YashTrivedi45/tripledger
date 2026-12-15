package app.tripledger.group.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for invitations. */
public interface InvitationRepository {

    Invitation insert(Invitation invitation);

    Optional<Invitation> findByCode(String code);

    Optional<Invitation> findById(ObjectId groupId, ObjectId id);

    List<Invitation> listByGroup(ObjectId groupId);

    void revoke(ObjectId groupId, ObjectId id);

    /** Atomically counts one use if the invitation is still usable; false if it is not. */
    boolean tryUse(ObjectId id, Instant now);
}
