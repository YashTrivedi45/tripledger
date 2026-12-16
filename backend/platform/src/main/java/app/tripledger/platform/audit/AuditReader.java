package app.tripledger.platform.audit;

import app.tripledger.platform.mongo.Collections;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.bson.conversions.Bson;
import org.bson.types.ObjectId;

/** Reads a group's audit trail. Callers check that the reader is a group admin. */
@ApplicationScoped
public class AuditReader {

    public record Entry(
            ObjectId id,
            ObjectId actorUserId,
            ObjectId actorMemberId,
            String actorType,
            String action,
            String entityType,
            ObjectId entityId,
            Map<String, Object> details,
            Instant createdAt) {}

    private final MongoCollection<AuditLogDocument> logs;

    AuditReader(Collections collections) {
        this.logs = collections.of(AuditLogDocument.class);
    }

    /** Newest first; {@code before} null for the latest. */
    public List<Entry> page(ObjectId groupId, ObjectId before, int limit) {
        Bson filter = before == null
                ? Filters.eq("groupId", groupId)
                : Filters.and(Filters.eq("groupId", groupId), Filters.lt("_id", before));
        return logs.find(filter).sort(Sorts.descending("_id")).limit(limit).into(new ArrayList<>()).stream()
                .map(AuditReader::toEntry)
                .toList();
    }

    /** Oldest first, at most {@code limit}. */
    public List<Entry> all(ObjectId groupId, int limit) {
        return logs
                .find(Filters.eq("groupId", groupId))
                .sort(Sorts.ascending("_id"))
                .limit(limit)
                .into(new ArrayList<>())
                .stream()
                .map(AuditReader::toEntry)
                .toList();
    }

    private static Entry toEntry(AuditLogDocument d) {
        return new Entry(
                d.id,
                d.actorUserId,
                d.actorMemberId,
                d.actorType,
                d.action,
                d.entityType,
                d.entityId,
                d.details == null ? Map.of() : d.details,
                d.createdAt);
    }
}
