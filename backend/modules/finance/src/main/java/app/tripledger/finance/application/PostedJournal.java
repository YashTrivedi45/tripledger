package app.tripledger.finance.application;

import app.tripledger.finance.domain.Journal;
import java.time.Instant;
import java.time.LocalDate;
import org.bson.types.ObjectId;

/** A journal as stored: immutable, except that a later reversal is linked through {@code reversedByJournalId}. */
public record PostedJournal(
        ObjectId id,
        ObjectId groupId,
        long seq,
        Journal journal,
        SourceRef source,
        ObjectId reversesJournalId,
        ObjectId reversedByJournalId,
        LocalDate effectiveDate,
        ObjectId postedByMemberId,
        Instant createdAt) {

    /** What the journal records. */
    public record SourceRef(String type, ObjectId id) {

        public static final String EXPENSE = "EXPENSE";
        public static final String CONTRIBUTION = "CONTRIBUTION";
        public static final String PAYMENT = "PAYMENT";
    }
}
