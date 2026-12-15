package app.tripledger.ai.application;

/** Where an extraction stands. Only PENDING, ASKING and PROPOSED are open; the rest are final. */
public enum ExtractionStatus {
    /** Waiting for the model. */
    PENDING,
    /** A question is in the chat, waiting for the member's answer. */
    ASKING,
    /** A proposal card is in the chat, waiting for confirm, edit or reject. */
    PROPOSED,
    /** A person confirmed it; it was handed to the finance module (which may still wait for the payer). */
    ACCEPTED,
    REJECTED,
    /** The member chose not to record it, or to use the form. */
    CANCELLED,
    /** A transaction TripLedger cannot record from chat (yet); the reason was posted. */
    UNSUPPORTED,
    /** No money transaction in the message. */
    IGNORED,
    /** Not read: assistant off, limit reached, or the member left. */
    SKIPPED,
    FAILED;

    public boolean isOpen() {
        return this == PENDING || this == ASKING || this == PROPOSED;
    }
}
