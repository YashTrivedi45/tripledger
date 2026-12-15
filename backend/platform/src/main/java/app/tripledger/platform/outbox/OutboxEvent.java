package app.tripledger.platform.outbox;

import java.time.Instant;
import java.util.Map;
import org.bson.types.ObjectId;

/** A committed domain event, as handlers see it. */
public record OutboxEvent(ObjectId id, ObjectId groupId, String type, Map<String, Object> payload, Instant createdAt) {

    public String string(String key) {
        Object v = payload.get(key);
        return v == null ? null : v.toString();
    }

    public ObjectId objectId(String key) {
        Object v = payload.get(key);
        if (v instanceof ObjectId id) {
            return id;
        }
        return v != null && ObjectId.isValid(v.toString()) ? new ObjectId(v.toString()) : null;
    }
}
