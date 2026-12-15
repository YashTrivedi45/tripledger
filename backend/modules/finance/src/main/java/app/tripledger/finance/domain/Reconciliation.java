package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.Collection;

/**
 * The figures of docs/ARCHITECTURE.md §4.4, computed from journals alone. Every figure is independent arithmetic over
 * the same journals, so they must agree; {@link #ok()} says whether they do.
 */
public record Reconciliation(
        BigDecimal totalExpenses,
        BigDecimal totalPaidPersonally,
        BigDecimal fundCollected,
        BigDecimal fundSpent,
        BigDecimal fundBalance,
        BigDecimal totalShares,
        BigDecimal totalReceivable,
        BigDecimal totalPayable,
        boolean ok) {

    public static Reconciliation of(Collection<Journal> journals) {
        BigDecimal expenses = Amounts.ZERO; // Σ amounts of expenses (personal + fund), net of reversals
        BigDecimal paidPersonally = Amounts.ZERO;
        BigDecimal collected = Amounts.ZERO;
        BigDecimal spent = Amounts.ZERO; // fund cash out: expenses + payouts
        BigDecimal shares = Amounts.ZERO;
        for (Journal j : journals) {
            BigDecimal sign = BigDecimal.valueOf(j.sign());
            BigDecimal fundIn = Amounts.ZERO;
            BigDecimal fundOut = Amounts.ZERO;
            BigDecimal memberIn = Amounts.ZERO;
            BigDecimal memberOut = Amounts.ZERO;
            for (JournalLine l : j.lines()) {
                // Use the original direction for reversals: the sign takes care of cancelling.
                BigDecimal dr = j.type() == JournalType.REVERSAL ? l.credit() : l.debit();
                BigDecimal cr = j.type() == JournalType.REVERSAL ? l.debit() : l.credit();
                if (l.account().isFund()) {
                    fundIn = fundIn.add(dr);
                    fundOut = fundOut.add(cr);
                } else {
                    memberIn = memberIn.add(dr);
                    memberOut = memberOut.add(cr);
                }
            }
            switch (j.effectiveType()) {
                case PERSONAL_EXPENSE, FUND_EXPENSE -> {
                    expenses = expenses.add(sign.multiply(memberOut.add(fundOut)));
                    paidPersonally = paidPersonally.add(sign.multiply(memberOut));
                    spent = spent.add(sign.multiply(fundOut));
                    shares = shares.add(sign.multiply(memberIn));
                }
                case CONTRIBUTION -> collected = collected.add(sign.multiply(fundIn));
                case FUND_PAYOUT -> {
                    spent = spent.add(sign.multiply(fundOut));
                }
                case REFUND, SETTLEMENT_PAYMENT, REVERSAL -> {
                    // Settlement payments move money between members only; refunds are Phase 7.
                }
            }
        }
        Balances balances = Balances.of(journals);
        BigDecimal fund = collected.subtract(spent);
        boolean ok = fund.compareTo(balances.fund()) == 0
                && fund.signum() >= 0
                && shares.compareTo(expenses) == 0
                && balances.reconciles()
                && balances.totalReceivable().subtract(balances.totalPayable()).compareTo(fund) == 0;
        return new Reconciliation(
                Amounts.of(expenses),
                Amounts.of(paidPersonally),
                Amounts.of(collected),
                Amounts.of(spent),
                Amounts.of(fund),
                Amounts.of(shares),
                balances.totalReceivable(),
                balances.totalPayable(),
                ok);
    }
}
