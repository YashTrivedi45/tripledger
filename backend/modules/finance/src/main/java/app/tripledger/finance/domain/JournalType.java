package app.tripledger.finance.domain;

/** What a journal records. Expenses paid wholly or partly from the fund are FUND_EXPENSE. */
public enum JournalType {
    PERSONAL_EXPENSE,
    FUND_EXPENSE,
    CONTRIBUTION,
    SETTLEMENT_PAYMENT,
    FUND_PAYOUT,
    REFUND,
    /** Cancels an earlier journal exactly: every line with debit and credit swapped. */
    REVERSAL
}
