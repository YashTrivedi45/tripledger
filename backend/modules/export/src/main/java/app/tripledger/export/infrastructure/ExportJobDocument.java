package app.tripledger.export.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "export_jobs")
public class ExportJobDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId requestedByUserId;
    public ObjectId requestedByMemberId;
    public String status;
    public int attempts;
    public Instant availableAt;
    public Instant leaseUntil;
    public long ledgerSeq;
    public String storageKey;
    public String fileName;
    public long sizeBytes;
    public String checksum;
    public String failure;
    public Instant createdAt;
    public Instant finishedAt;
    public Instant expiresAt;
}
