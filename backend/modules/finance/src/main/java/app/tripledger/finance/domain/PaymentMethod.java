package app.tripledger.finance.domain;

/** How money changed hands, as reported by people. Equora never moves money itself. */
public enum PaymentMethod {
    UPI,
    CASH,
    BANK,
    OTHER
}
