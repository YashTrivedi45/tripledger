package app.tripledger.payment.domain;

import java.util.Set;

/**
 * A settlement payment's life (docs/ARCHITECTURE.md §7.2):
 *
 * <ul>
 *   <li>INITIATED: the payer opened a UPI link/QR; nothing is known yet. Expires if not claimed.
 *   <li>CLAIMED: the payer says they paid (optionally with the bank's UTR).
 *   <li>CONFIRMED: the receiver (or an admin) confirms the money arrived; posted to the ledger. Final.
 *   <li>DISPUTED: the receiver says it did not arrive; an admin resolves it (confirm or cancel).
 *   <li>CANCELLED / EXPIRED: withdrawn, or a UPI link never claimed. Final.
 * </ul>
 *
 * INITIATED, CLAIMED and DISPUTED payments are reserved in the settlement plan, so nobody is asked to pay twice.
 */
public enum PaymentStatus {
    INITIATED,
    CLAIMED,
    CONFIRMED,
    DISPUTED,
    CANCELLED,
    EXPIRED;

    private static final Set<PaymentStatus> OPEN = Set.of(INITIATED, CLAIMED, DISPUTED);

    /** Still under way: reserved in the plan and can still change. */
    public boolean isOpen() {
        return OPEN.contains(this);
    }
}
