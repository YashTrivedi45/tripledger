package app.tripledger.payment.application;

import app.tripledger.payment.domain.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import org.bson.types.ObjectId;

/**
 * A payment made to carry out one step of a settlement plan, in full or in part. {@code fromMemberId} null: money
 * from the common fund, handed over by the fund holder ({@code executorMemberId}).
 */
public record SettlementPayment(
        ObjectId id,
        ObjectId groupId,
        ObjectId settlementId,
        int planVersion,
        String stepId,
        String stepKind,
        ObjectId fromMemberId,
        ObjectId toMemberId,
        ObjectId executorMemberId,
        BigDecimal amount,
        String currency,
        String note,
        PaymentStatus status,
        ObjectId recordedByMemberId,
        ObjectId confirmedByMemberId,
        Instant confirmedAt,
        ObjectId cancelledByMemberId,
        Instant cancelledAt,
        String cancelReason,
        ObjectId journalId,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    public boolean fromFund() {
        return fromMemberId == null;
    }

    public boolean involves(ObjectId memberId) {
        return memberId.equals(toMemberId)
                || memberId.equals(fromMemberId)
                || memberId.equals(executorMemberId)
                || memberId.equals(recordedByMemberId);
    }

    SettlementPayment confirmed(ObjectId by, ObjectId journal, Instant at) {
        return new SettlementPayment(
                id,
                groupId,
                settlementId,
                planVersion,
                stepId,
                stepKind,
                fromMemberId,
                toMemberId,
                executorMemberId,
                amount,
                currency,
                note,
                PaymentStatus.CONFIRMED,
                recordedByMemberId,
                by,
                at,
                null,
                null,
                null,
                journal,
                createdAt,
                at,
                version + 1);
    }

    SettlementPayment cancelled(ObjectId by, String reason, Instant at) {
        return new SettlementPayment(
                id,
                groupId,
                settlementId,
                planVersion,
                stepId,
                stepKind,
                fromMemberId,
                toMemberId,
                executorMemberId,
                amount,
                currency,
                note,
                PaymentStatus.CANCELLED,
                recordedByMemberId,
                null,
                null,
                by,
                at,
                reason,
                null,
                createdAt,
                at,
                version + 1);
    }
}
