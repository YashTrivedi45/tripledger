package app.tripledger.payment.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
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
    public String method;
    public String note;
    public String status;
    public String upiTxnRef;
    public String utr;
    public ObjectId evidenceReceiptId;
    public Instant expiresAt;
    public ObjectId recordedByMemberId;
    public ObjectId confirmedByMemberId;
    public Instant confirmedAt;
    public String disputeReason;
    public ObjectId closedByMemberId;
    public Instant closedAt;
    public String closeReason;
    public ObjectId journalId;
    public List<ChangeDocument> history;
    public Instant createdAt;
    public Instant updatedAt;
    public long version;

    public static class ChangeDocument {
        public String status;
        public Instant at;
        public ObjectId byMemberId;
        public String note;
    }
}
