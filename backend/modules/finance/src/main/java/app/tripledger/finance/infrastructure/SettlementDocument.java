package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "settlements")
public class SettlementDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public int planVersion;
    public long basedOnLedgerSeq;
    public String status;
    public Map<String, BigDecimal> ledgerNets;
    public Map<String, BigDecimal> outstanding;
    public BigDecimal fundBalance;
    public BigDecimal fundRemaining;
    public ObjectId custodianMemberId;
    public List<Step> steps;
    public List<Reserved> reserved;
    public BigDecimal totalReceivable;
    public BigDecimal totalPayable;
    public String algorithm;
    public Instant createdAt;
    public Instant publishedAt;
    public ObjectId publishedByMemberId;

    public static class Step {
        public String stepId;
        public String kind;
        public ObjectId fromMemberId;
        public ObjectId toMemberId;
        public BigDecimal amount;
    }

    public static class Reserved {
        public ObjectId paymentId;
        public ObjectId fromMemberId;
        public ObjectId toMemberId;
        public BigDecimal amount;
    }
}
