package app.tripledger.export.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

public interface ExportJobRepository {

    void insert(ExportJob job);

    Optional<ExportJob> find(ObjectId groupId, ObjectId id);

    /** Newest first. */
    List<ExportJob> list(ObjectId groupId, int limit);

    /** A job of this group still waiting or being built. */
    Optional<ExportJob> active(ObjectId groupId);

    /** Takes one waiting job (or one whose builder stopped answering) and marks it RUNNING until the lease ends. */
    Optional<ExportJob> claim(Instant now, Instant leaseUntil, int maxAttempts);

    void ready(
            ObjectId id,
            long ledgerSeq,
            String key,
            String fileName,
            long size,
            String checksum,
            Instant at,
            Instant expiresAt);

    void failed(ObjectId id, String failure, Instant at);

    /** Back to waiting, to try again after the given time. */
    void retryLater(ObjectId id, Instant at);

    /** READY jobs whose download window has passed. */
    List<ExportJob> lapsed(Instant now, int limit);

    void expired(ObjectId id);

    /** For exports stuck after too many attempts. */
    List<ExportJob> exhausted(int maxAttempts, Instant now, int limit);
}
