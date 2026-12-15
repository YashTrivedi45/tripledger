package app.tripledger.finance.domain;

/** Lifecycle of a common-fund contribution: the custodian confirms they received the money. */
public enum ContributionStatus {
    PROPOSED,
    CONFIRMED,
    /** The custodian did not receive it (or the claim was withdrawn). */
    REJECTED,
    /** Voided by an admin after confirmation. */
    REVERSED
}
