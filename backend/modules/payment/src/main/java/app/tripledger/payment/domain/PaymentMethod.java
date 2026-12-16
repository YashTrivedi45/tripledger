package app.tripledger.payment.domain;

/** How the money moved. UPI payments start from a link or QR the app made; the others are recorded after the fact. */
public enum PaymentMethod {
    UPI,
    CASH,
    BANK_TRANSFER,
    OTHER
}
