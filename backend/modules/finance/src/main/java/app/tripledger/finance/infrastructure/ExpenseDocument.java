package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

@MongoEntity(collection = "expenses")
public class ExpenseDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public String clientRef;
    public String status;
    public List<Source> fundingSources;
    public BigDecimal amount;
    public String currency;
    public String category;
    public String description;
    public LocalDate expenseDate;
    public String splitType;
    public Map<String, BigDecimal> splitValues;
    public List<Share> splits;
    public String channel;
    public ObjectId journalId;
    public ObjectId supersedesExpenseId;
    public ObjectId supersededByExpenseId;
    public ObjectId proposedByMemberId;
    public ObjectId confirmedByMemberId;
    public Instant confirmedAt;
    public ObjectId closedByMemberId;
    public Instant closedAt;
    public String closeReason;
    public Instant createdAt;
    public Instant updatedAt;
    public long version;

    public static class Source {
        /** MEMBER or FUND. */
        public String type;

        public ObjectId memberId;
        public BigDecimal amount;
    }

    public static class Share {
        public ObjectId memberId;
        public BigDecimal amount;
    }
}
