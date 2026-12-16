package app.tripledger.payment.domain;

/**
 * A settlement payment's life: CLAIMED (someone says the money moved; it is reserved in the plan) then CONFIRMED by
 * the receiver or an admin (posted to the ledger), or CANCELLED before that. A confirmed payment never changes.
 */
public enum PaymentStatus {
    CLAIMED,
    CONFIRMED,
    CANCELLED
}
