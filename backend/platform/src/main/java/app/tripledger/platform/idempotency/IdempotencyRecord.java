package app.tripledger.platform.idempotency;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** Stored outcome of a request made with an {@code Idempotency-Key} ({@code idempotency_keys}, TTL 48 h). */
@MongoEntity(collection = "idempotency_keys")
public class IdempotencyRecord {

    public enum Status {
        IN_PROGRESS,
        COMPLETED
    }

    @BsonId
    public ObjectId id;

    public ObjectId userId;
    public String key;
    public String requestHash;
    public Status status;
    /** JSON of the original response body, replayed verbatim for retries. */
    public String responseJson;

    public Instant createdAt;
    public Instant completedAt;
}
