package app.tripledger.notification.domain;

/** What a notification is about (docs/ARCHITECTURE.md §5, {@code notifications}). */
public enum NotificationType {
    CONFIRMATION_REQUEST,
    EXPENSE_CONFIRMED,
    CONTRIBUTION,
    PAYMENT_RECEIVED,
    PAYMENT_DISPUTED,
    SETTLEMENT_CHANGED,
    PAYMENT_REMINDER,
    EXPORT_READY,
    UPDATE
}
