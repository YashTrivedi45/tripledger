package app.tripledger.finance.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** One journal with its lines, written atomically. Never updated except {@code reversedByJournalId}. */
@MongoEntity(collection = "financial_ledger")
public class JournalDocument {

    @BsonId
    public ObjectId id;

    public ObjectId groupId;
    public long seq;
    public String type;
    public String reversedType;
    public List<Line> lines;
    public String sourceType;
    public ObjectId sourceId;
    /**
     * Unique per group: {@code <type>:<sourceId>} for postings, {@code REVERSAL:<journalId>} for reversals. The
     * database itself refuses a second posting for the same expense or a second reversal of the same journal.
     */
    public String postingKey;

    public ObjectId reversesJournalId;
    public ObjectId reversedByJournalId;
    public LocalDate effectiveDate;
    public ObjectId postedByMemberId;
    public Instant createdAt;

    public static class Line {
        /** MEMBER or FUND_CASH. */
        public String account;

        public ObjectId memberId;
        public BigDecimal debit;
        public BigDecimal credit;
    }
}
