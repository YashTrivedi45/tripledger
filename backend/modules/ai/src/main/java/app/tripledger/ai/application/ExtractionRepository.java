package app.tripledger.ai.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

public interface ExtractionRepository {

    /** Thrown when this message (and index) already has an extraction. */
    class DuplicateException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    Extraction insert(Extraction e);

    Optional<Extraction> findById(ObjectId groupId, ObjectId id);

    Optional<Extraction> findById(ObjectId id);

    /** Replaces {@code e} if its stored version is {@code e.version() - 1}. */
    Optional<Extraction> updateIfVersion(Extraction e);

    List<Extraction> list(ObjectId groupId, List<ExtractionStatus> statuses, int limit);

    /** Open proposals created since {@code since}, for duplicate detection. */
    List<Extraction> proposedSince(ObjectId groupId, Instant since);

    /** PENDING extractions due for (another) attempt. */
    List<Extraction> due(Instant now, int limit);
}
