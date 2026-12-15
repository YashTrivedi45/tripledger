package app.tripledger.finance.application;

/** Outbox event types published by the finance module. Payload: {@code text} (a one-line summary), ids. */
public final class FinanceEvents {

    public static final String EXPENSE_PROPOSED = "finance.expense-proposed";
    public static final String EXPENSE_CONFIRMED = "finance.expense-confirmed";
    public static final String EXPENSE_REJECTED = "finance.expense-rejected";
    public static final String EXPENSE_CORRECTED = "finance.expense-corrected";
    public static final String EXPENSE_REVERSED = "finance.expense-reversed";
    public static final String CONTRIBUTION_PROPOSED = "finance.contribution-proposed";
    public static final String CONTRIBUTION_CONFIRMED = "finance.contribution-confirmed";
    public static final String CONTRIBUTION_REJECTED = "finance.contribution-rejected";
    public static final String CONTRIBUTION_REVERSED = "finance.contribution-reversed";

    public static final java.util.Set<String> ALL = java.util.Set.of(
            EXPENSE_PROPOSED,
            EXPENSE_CONFIRMED,
            EXPENSE_REJECTED,
            EXPENSE_CORRECTED,
            EXPENSE_REVERSED,
            CONTRIBUTION_PROPOSED,
            CONTRIBUTION_CONFIRMED,
            CONTRIBUTION_REJECTED,
            CONTRIBUTION_REVERSED);

    private FinanceEvents() {}
}
