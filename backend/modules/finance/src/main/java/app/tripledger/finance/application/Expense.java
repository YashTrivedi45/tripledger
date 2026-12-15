package app.tripledger.finance.application;

import app.tripledger.finance.domain.ExpenseCategory;
import app.tripledger.finance.domain.ExpenseStatus;
import app.tripledger.finance.domain.SplitType;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;

/** An expense and its splits. Corrections create a new expense that links back ({@code supersedesExpenseId}). */
public record Expense(
        ObjectId id,
        ObjectId groupId,
        String clientRef,
        ExpenseStatus status,
        List<Source> fundingSources,
        BigDecimal amount,
        String currency,
        ExpenseCategory category,
        String description,
        LocalDate expenseDate,
        SplitType splitType,
        /** Raw EXACT amounts, percentages or weights by memberId hex, to reproduce the split. Empty for EQUAL. */
        Map<String, BigDecimal> splitValues,
        List<Share> splits,
        String channel,
        ObjectId journalId,
        ObjectId supersedesExpenseId,
        ObjectId supersededByExpenseId,
        ObjectId proposedByMemberId,
        ObjectId confirmedByMemberId,
        Instant confirmedAt,
        /** Who rejected, reversed or corrected it, when and why. */
        ObjectId closedByMemberId,
        Instant closedAt,
        String closeReason,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    /** A payer: a member out of pocket, or the common fund when {@code memberId} is null. */
    public record Source(ObjectId memberId, BigDecimal amount) {

        public boolean isFund() {
            return memberId == null;
        }
    }

    public record Share(ObjectId memberId, BigDecimal amount) {}

    public boolean paidFromFund() {
        return fundingSources.stream().anyMatch(Source::isFund);
    }

    public List<ObjectId> participantIds() {
        return splits.stream().map(Share::memberId).toList();
    }
}
