package app.tripledger.platform.audit;

import io.quarkus.mongodb.panache.PanacheMongoRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * Writes audit entries. Call it inside the same {@code @Transactional} method as the change being audited, so the
 * audit record exists if and only if the change was committed.
 */
@ApplicationScoped
public class AuditWriter implements PanacheMongoRepositoryBase<AuditLogDocument, ObjectId> {

    private final Clock clock;

    AuditWriter(Clock clock) {
        this.clock = clock;
    }

    public record Entry(
            ObjectId groupId,
            ObjectId actorUserId,
            ObjectId actorMemberId,
            String action,
            String entityType,
            ObjectId entityId,
            Map<String, Object> details) {}

    public void record(Entry e) {
        AuditLogDocument doc = new AuditLogDocument();
        doc.groupId = e.groupId();
        doc.actorUserId = e.actorUserId();
        doc.actorMemberId = e.actorMemberId();
        doc.actorType = e.actorUserId() == null ? "SYSTEM" : "USER";
        doc.action = e.action();
        doc.entityType = e.entityType();
        doc.entityId = e.entityId();
        doc.details = e.details() == null ? Map.of() : e.details();
        doc.createdAt = Instant.now(clock);
        persist(doc);
    }
}
