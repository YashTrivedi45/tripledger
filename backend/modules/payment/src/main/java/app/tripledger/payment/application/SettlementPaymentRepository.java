package app.tripledger.payment.application;

import app.tripledger.payment.domain.PaymentStatus;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

public interface SettlementPaymentRepository {

    /** One bank reference cannot back two payments in a group. */
    class DuplicateUtrException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }

    void insert(SettlementPayment payment);

    Optional<SettlementPayment> findById(ObjectId groupId, ObjectId id);

    /** Replaces the stored payment if it is still at {@code payment.version() - 1}; empty if someone got there first. */
    Optional<SettlementPayment> updateIfVersion(SettlementPayment payment);

    /** Newest first; {@code statuses} empty for all. */
    List<SettlementPayment> list(ObjectId groupId, Collection<PaymentStatus> statuses, int limit);

    /** INITIATED payments whose link lapsed, across groups, oldest first. */
    List<SettlementPayment> expiredInitiated(Instant now, int limit);

    /** CLAIMED payments last changed before {@code before}, across groups (for reminders). */
    List<SettlementPayment> claimedBefore(Instant before, int limit);
}
