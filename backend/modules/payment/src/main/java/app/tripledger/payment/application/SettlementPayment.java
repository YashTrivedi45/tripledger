package app.tripledger.payment.application;

import app.tripledger.payment.domain.PaymentMethod;
import app.tripledger.payment.domain.PaymentStatus;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * A payment made to carry out one step of a settlement plan, in full or in part. {@code fromMemberId} null: money
 * from the common fund, handed over by the fund holder ({@code executorMemberId}). Every status change is kept in
 * {@code history}; nothing is overwritten.
 *
 * @param upiTxnRef our reference in the UPI link ({@code tr}), for UPI payments
 * @param utr the bank's 12-digit reference, as given by the payer
 * @param evidenceReceiptId a screenshot or receipt the payer attached
 * @param expiresAt when an INITIATED payment lapses if nobody claims it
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
        PaymentMethod method,
        String note,
        PaymentStatus status,
        String upiTxnRef,
        String utr,
        ObjectId evidenceReceiptId,
        Instant expiresAt,
        ObjectId recordedByMemberId,
        ObjectId confirmedByMemberId,
        Instant confirmedAt,
        String disputeReason,
        ObjectId closedByMemberId,
        Instant closedAt,
        String closeReason,
        ObjectId journalId,
        List<Change> history,
        Instant createdAt,
        Instant updatedAt,
        long version) {

    /** One step in the payment's life: who moved it to {@code status}, when, and why. */
    public record Change(PaymentStatus status, Instant at, ObjectId byMemberId, String note) {}

    public boolean fromFund() {
        return fromMemberId == null;
    }

    public boolean involves(ObjectId memberId) {
        return memberId.equals(toMemberId)
                || memberId.equals(fromMemberId)
                || memberId.equals(executorMemberId)
                || memberId.equals(recordedByMemberId);
    }

    Builder next(PaymentStatus to, ObjectId by, String note, Instant at) {
        Builder b = new Builder(this);
        b.status = to;
        b.updatedAt = at;
        b.version = version + 1;
        b.history.add(new Change(to, at, by, note));
        return b;
    }

    /** A copy with a new status; the rest of the fields change only through the builder's setters. */
    static final class Builder {
        private final SettlementPayment p;
        PaymentStatus status;
        String utr;
        ObjectId evidenceReceiptId;
        ObjectId confirmedByMemberId;
        Instant confirmedAt;
        String disputeReason;
        ObjectId closedByMemberId;
        Instant closedAt;
        String closeReason;
        ObjectId journalId;
        final List<Change> history;
        Instant updatedAt;
        long version;

        private Builder(SettlementPayment p) {
            this.p = p;
            this.utr = p.utr;
            this.evidenceReceiptId = p.evidenceReceiptId;
            this.confirmedByMemberId = p.confirmedByMemberId;
            this.confirmedAt = p.confirmedAt;
            this.disputeReason = p.disputeReason;
            this.closedByMemberId = p.closedByMemberId;
            this.closedAt = p.closedAt;
            this.closeReason = p.closeReason;
            this.journalId = p.journalId;
            this.history = new ArrayList<>(p.history);
        }

        SettlementPayment build() {
            return new SettlementPayment(
                    p.id,
                    p.groupId,
                    p.settlementId,
                    p.planVersion,
                    p.stepId,
                    p.stepKind,
                    p.fromMemberId,
                    p.toMemberId,
                    p.executorMemberId,
                    p.amount,
                    p.currency,
                    p.method,
                    p.note,
                    status,
                    p.upiTxnRef,
                    utr,
                    evidenceReceiptId,
                    p.expiresAt,
                    p.recordedByMemberId,
                    confirmedByMemberId,
                    confirmedAt,
                    disputeReason,
                    closedByMemberId,
                    closedAt,
                    closeReason,
                    journalId,
                    List.copyOf(history),
                    p.createdAt,
                    updatedAt,
                    version);
        }
    }
}
