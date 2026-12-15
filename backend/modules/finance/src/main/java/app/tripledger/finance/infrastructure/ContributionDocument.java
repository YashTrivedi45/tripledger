package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "contributions")
public class ContributionDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public String clientRef;
    public ObjectId memberId;
    public BigDecimal amount;
    public String currency;
    public String method;
    public String reference;
    public String note;
    public String status;
    public ObjectId proposedByMemberId;
    public ObjectId confirmedByMemberId;
    public Instant confirmedAt;
    public ObjectId closedByMemberId;
    public Instant closedAt;
    public String closeReason;
    public ObjectId journalId;
    public Instant createdAt;
    public Instant updatedAt;
    public long version;
}
