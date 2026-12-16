package app.tripledger.payment.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "settlement_payments")
public class SettlementPaymentDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId settlementId;
    public int planVersion;
    public String stepId;
    public String stepKind;
    public ObjectId fromMemberId;
    public ObjectId toMemberId;
    public ObjectId executorMemberId;
    public BigDecimal amount;
    public String currency;
    public String note;
    public String status;
    public ObjectId recordedByMemberId;
    public ObjectId confirmedByMemberId;
    public Instant confirmedAt;
    public ObjectId cancelledByMemberId;
    public Instant cancelledAt;
    public String cancelReason;
    public ObjectId journalId;
    public Instant createdAt;
    public Instant updatedAt;
    public long version;
}
