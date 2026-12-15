package app.tripledger.ai.domain;

/** What a message describes (§6.3). Only the first three are recorded in this release; the rest are explained. */
public enum TxType {
    PERSONAL_EXPENSE,
    COMMON_FUND_CONTRIBUTION,
    COMMON_FUND_EXPENSE,
    REIMBURSEMENT,
    REFUND,
    SETTLEMENT_PAYMENT,
    PAYMENT_CONFIRMATION,
    CONTRIBUTION_TARGET,
    NOT_FINANCIAL
}
