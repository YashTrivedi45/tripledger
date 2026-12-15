package app.tripledger.finance.domain;

/** Lifecycle of an expense. Only CONFIRMED expenses have a journal; nothing is ever deleted. */
public enum ExpenseStatus {
    /** Recorded but waiting for the payer (or the custodian, or an admin) to confirm. No effect on balances. */
    PROPOSED,
    CONFIRMED,
    /** Turned down before confirmation (or withdrawn by its author). */
    REJECTED,
    /** Voided by an admin: a reversal journal cancelled it. */
    REVERSED,
    /** Replaced by a corrected version (which links back to it). */
    SUPERSEDED
}
