package app.tripledger.file.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import java.util.List;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "receipts")
public class ReceiptDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId uploadedByMemberId;
    public String storageKey;
    public String mime;
    public long sizeBytes;
    public String sha256;
    public String status;
    public String rejectReason;
    public List<LinkDocument> linked;
    public Instant createdAt;
    public Instant completedAt;
    public long version;

    public static class LinkDocument {
        public String type;
        public ObjectId targetId;
        public ObjectId byMemberId;
        public Instant at;
    }
}
