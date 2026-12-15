package app.tripledger.platform.audit;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** Append-only audit record ({@code audit_logs}). Never updated or deleted. */
@MongoEntity(collection = "audit_logs")
public class AuditLogDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId actorUserId;
    public ObjectId actorMemberId;
    /** USER, SYSTEM, AI or WEBHOOK. */
    public String actorType;

    public String action;
    public String entityType;
    public ObjectId entityId;
    /** Small, PII-minimized description of what changed. */
    public Map<String, Object> details;

    public String requestId;
    public Instant createdAt;
}
