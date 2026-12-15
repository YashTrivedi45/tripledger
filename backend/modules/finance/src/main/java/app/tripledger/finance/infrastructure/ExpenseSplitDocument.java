package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** One row per participant of an expense (for per-member queries and the Excel register); mirrors the status. */
@MongoEntity(collection = "expense_splits")
public class ExpenseSplitDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public ObjectId expenseId;
    public ObjectId memberId;
    public BigDecimal shareAmount;
    public BigDecimal inputValue;
    public String status;
    public Instant createdAt;
}
