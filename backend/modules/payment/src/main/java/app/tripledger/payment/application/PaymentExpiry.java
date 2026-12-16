package app.tripledger.payment.application;

import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import org.jboss.logging.Logger;

/** Releases UPI payments that were started but never claimed, so the plan asks for them again. */
@ApplicationScoped
class PaymentExpiry {

    private static final Logger LOG = Logger.getLogger(PaymentExpiry.class);

    private final SettlementPaymentService payments;

    PaymentExpiry(SettlementPaymentService payments) {
        this.payments = payments;
    }

    @Scheduled(
            every = "${tripledger.payments.expiry-sweep-every:60s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void sweep() {
        int n = payments.expireLapsed(200);
        if (n > 0) {
            LOG.infof("Expired %d unclaimed UPI payments", n);
        }
    }
}
