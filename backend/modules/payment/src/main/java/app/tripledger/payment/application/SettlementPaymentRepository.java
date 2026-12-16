package app.tripledger.payment.application;

import app.tripledger.payment.domain.PaymentStatus;
import java.util.List;
import java.util.Optional;
import org.bson.types.ObjectId;

public interface SettlementPaymentRepository {

    void insert(SettlementPayment payment);

    Optional<SettlementPayment> findById(ObjectId groupId, ObjectId id);

    /** Replaces the stored payment if it is still at {@code payment.version() - 1}; empty if someone got there first. */
    Optional<SettlementPayment> updateIfVersion(SettlementPayment payment);

    /** Newest first; {@code status} null for all. */
    List<SettlementPayment> list(ObjectId groupId, PaymentStatus status, int limit);
}
