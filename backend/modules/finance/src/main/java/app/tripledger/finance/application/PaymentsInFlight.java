package app.tripledger.finance.application;

import java.math.BigDecimal;
import java.util.List;
import org.bson.types.ObjectId;

/**
 * Settlement payments recorded but not yet confirmed (implemented by the payment module). The plan treats them as
 * done so nobody is asked to pay the same money twice; if one is cancelled, the next plan asks for it again.
 */
public interface PaymentsInFlight {

    /** {@code fromMemberId} null: a payout from the fund. */
    record Payment(ObjectId paymentId, ObjectId fromMemberId, ObjectId toMemberId, BigDecimal amount) {}

    List<Payment> inFlight(ObjectId groupId);
}
