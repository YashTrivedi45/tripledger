package app.tripledger.payment.domain;

import java.math.BigDecimal;

/**
 * Who may do what with a settlement payment. {@code executor} is who hands over the money: the payer, or the fund
 * holder for money from the common fund. The person paying can never confirm their own payment: only the receiver
 * or an admin can say the money arrived.
 */
public final class PaymentRules {

    private PaymentRules() {}

    /** The payer, the receiver or an admin may record a payment made another way (cash, bank transfer). */
    public static boolean mayRecord(boolean isExecutor, boolean isReceiver, boolean isAdmin) {
        return isExecutor || isReceiver || isAdmin;
    }

    /** Only the one paying starts a UPI payment: it opens their own UPI app. */
    public static boolean mayInitiateUpi(boolean isExecutor) {
        return isExecutor;
    }

    /** A recorded payment counts at once when the receiver or an admin records it (they vouch the money arrived). */
    public static boolean confirmsOnRecord(boolean isReceiver, boolean isAdmin) {
        return isReceiver || isAdmin;
    }

    /** "I've paid": the one paying, or whoever started the payment. */
    public static boolean mayClaim(PaymentStatus status, boolean isExecutor, boolean isRecorder) {
        return status == PaymentStatus.INITIATED && (isExecutor || isRecorder);
    }

    /** The receiver or an admin confirms; a disputed payment only an admin can settle. */
    public static boolean mayConfirm(PaymentStatus status, boolean isReceiver, boolean isAdmin) {
        return switch (status) {
            case INITIATED, CLAIMED -> isReceiver || isAdmin;
            case DISPUTED -> isAdmin;
            default -> false;
        };
    }

    /** Only the receiver can say the money did not arrive. */
    public static boolean mayDispute(PaymentStatus status, boolean isReceiver) {
        return isReceiver && (status == PaymentStatus.CLAIMED || status == PaymentStatus.INITIATED);
    }

    /**
     * Anyone party to it, or an admin, may withdraw an open payment. A disputed one: the payer (taking back the claim)
     * or an admin; the receiver already said what they had to.
     */
    public static boolean mayCancel(
            PaymentStatus status, boolean isExecutor, boolean isReceiver, boolean isRecorder, boolean isAdmin) {
        return switch (status) {
            case INITIATED, CLAIMED -> isExecutor || isReceiver || isRecorder || isAdmin;
            case DISPUTED -> isExecutor || isAdmin;
            default -> false;
        };
    }

    /** A payment amount in rupees and paise: positive, at most two decimals; null if not. */
    public static BigDecimal validAmount(BigDecimal value) {
        if (value == null || value.signum() <= 0) {
            return null;
        }
        BigDecimal v = value.stripTrailingZeros();
        if (v.scale() > 2) {
            return null;
        }
        return v.setScale(2);
    }
}
