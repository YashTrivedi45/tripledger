package app.tripledger.finance.application;

import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for contributions. */
public interface ContributionRepository {

    /** Thrown when {@code clientRef} or {@code reference} was already used in the group. */
    final class DuplicateException extends RuntimeException {
        private static final long serialVersionUID = 1L;
        private final String field;

        public DuplicateException(String field) {
            this.field = field;
        }

        public String field() {
            return field;
        }
    }

    Contribution insert(Contribution contribution);

    Optional<Contribution> findById(ObjectId groupId, ObjectId id);

    Optional<Contribution> findByClientRef(ObjectId groupId, String clientRef);

    Optional<Contribution> updateIfVersion(Contribution contribution);

    List<Contribution> list(ObjectId groupId, ObjectId memberId, int limit);

    List<Contribution> listProposed(ObjectId groupId);
}
