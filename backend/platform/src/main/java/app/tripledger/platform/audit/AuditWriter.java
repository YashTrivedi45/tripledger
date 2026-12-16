package app.tripledger.platform.audit;

import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import org.bson.types.ObjectId;

/**
 * Writes audit entries. Call it inside the same {@code @MongoTransactional} method as the change being audited, so the
 * audit record exists if and only if the change was committed.
 */
@ApplicationScoped
public class AuditWriter {

    private final MongoCollection<AuditLogDocument> logs;
    private final Clock clock;

    AuditWriter(Collections collections, Clock clock) {
        this.logs = collections.of(AuditLogDocument.class);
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
        doc.requestId = app.tripledger.platform.ops.RequestIdFilter.current();
        doc.createdAt = Instant.now(clock);
        doc.id = new ObjectId();
        MongoTx.insert(logs, doc);
    }
}
