package app.tripledger.payment.application;

import app.tripledger.finance.application.PaymentsInFlight;
import app.tripledger.payment.domain.PaymentStatus;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.List;
import org.bson.types.ObjectId;

/** Recorded payments awaiting confirmation are reserved in the settlement plan, so nobody pays twice. */
@ApplicationScoped
class ClaimedPaymentsInFlight implements PaymentsInFlight {

    private final SettlementPaymentRepository payments;

    ClaimedPaymentsInFlight(SettlementPaymentRepository payments) {
        this.payments = payments;
    }

    @Override
    public List<Payment> inFlight(ObjectId groupId) {
        return payments.list(groupId, PaymentStatus.CLAIMED, 10_000).stream()
                .map(p -> new Payment(p.id(), p.fromMemberId(), p.toMemberId(), p.amount()))
                .toList();
    }
}
