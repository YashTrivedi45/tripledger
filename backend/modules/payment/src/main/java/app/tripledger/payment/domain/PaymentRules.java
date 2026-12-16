package app.tripledger.payment.domain;

/**
 * Who may do what with a settlement payment. {@code executor} is who hands over the money: the payer, or the fund
 * holder for money from the common fund.
 */
public final class PaymentRules {

    private PaymentRules() {}

    /** The payer, the receiver or an admin may record a payment. */
    public static boolean mayRecord(boolean isExecutor, boolean isReceiver, boolean isAdmin) {
        return isExecutor || isReceiver || isAdmin;
    }

    /**
     * A payment counts at once when the receiver or an admin records it (they vouch the money arrived), or when the
     * fund holder keeps their own share of the fund (executor and receiver are the same person).
     */
    public static boolean confirmsOnRecord(boolean isReceiver, boolean isAdmin) {
        return isReceiver || isAdmin;
    }

    /** Only the receiver or an admin may confirm: the payer saying so is not proof. */
    public static boolean mayConfirm(boolean isReceiver, boolean isAdmin) {
        return isReceiver || isAdmin;
    }

    /** Anyone party to it, or an admin, may withdraw a payment that is not confirmed yet. */
    public static boolean mayCancel(boolean isExecutor, boolean isReceiver, boolean isRecorder, boolean isAdmin) {
        return isExecutor || isReceiver || isRecorder || isAdmin;
    }

    /** A payment amount in rupees and paise: positive, at most two decimals; null if not. */
    public static java.math.BigDecimal validAmount(java.math.BigDecimal value) {
        if (value == null || value.signum() <= 0) {
            return null;
        }
        java.math.BigDecimal v = value.stripTrailingZeros();
        if (v.scale() > 2) {
            return null;
        }
        return v.setScale(2);
    }
}
