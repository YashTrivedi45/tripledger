package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** Cached balances per group, updated in the posting transaction. Always recomputable from the ledger. */
@MongoEntity(collection = "finance_balances")
public class BalanceProjectionDocument {

    @BsonId
    public ObjectId id;

    public long seq;
    public BigDecimal fund;
    public Map<String, BigDecimal> members;
    public Instant updatedAt;
}
