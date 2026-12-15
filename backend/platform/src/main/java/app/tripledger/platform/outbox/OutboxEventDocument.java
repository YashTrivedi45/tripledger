package app.tripledger.platform.outbox;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** A domain event waiting to be (or already) handled ({@code outbox_events}). */
@MongoEntity(collection = "outbox_events")
public class OutboxEventDocument {

    public static final String PENDING = "PENDING";
    public static final String PROCESSING = "PROCESSING";
    public static final String DONE = "DONE";
    public static final String FAILED = "FAILED";

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public String type;
    public Map<String, Object> payload;
    public String status;
    public int attempts;
    public Instant availableAt;
    /** While PROCESSING: when the claim expires and another dispatcher may take the event over. */
    public Instant leaseUntil;

    public Instant createdAt;
    public Instant processedAt;
    public String lastError;
}
