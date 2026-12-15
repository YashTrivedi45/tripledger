package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "common_fund_transactions")
public class FundTransactionDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public String type;
    public BigDecimal amount;
    public BigDecimal balanceAfter;
    public ObjectId memberId;
    public String sourceType;
    public ObjectId sourceId;
    public ObjectId journalId;
    public ObjectId custodianMemberId;
    public String description;
    public Instant occurredAt;
}
