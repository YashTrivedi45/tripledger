package app.tripledger.notification.domain;

/** Delivery of one notification to the user's phones. The in-app feed is the record either way. */
public enum PushStatus {
    PENDING,
    SENDING,
    SENT,
    NO_DEVICE,
    FAILED,
    /** Push is turned off on this server. */
    SKIPPED
}
