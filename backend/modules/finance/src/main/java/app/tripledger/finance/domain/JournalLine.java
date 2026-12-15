package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.Objects;

/** One side of a journal: either a debit or a credit on one account, never both. */
public record JournalLine(Account account, BigDecimal debit, BigDecimal credit) {

    public JournalLine {
        Objects.requireNonNull(account, "account");
        debit = Amounts.of(debit == null ? BigDecimal.ZERO : debit);
        credit = Amounts.of(credit == null ? BigDecimal.ZERO : credit);
        if (debit.signum() < 0 || credit.signum() < 0) {
            throw new IllegalArgumentException("Journal amounts are never negative");
        }
        if ((debit.signum() > 0) == (credit.signum() > 0)) {
            throw new IllegalArgumentException("A line is either a debit or a credit");
        }
    }

    public static JournalLine debit(Account account, BigDecimal amount) {
        return new JournalLine(account, amount, null);
    }

    public static JournalLine credit(Account account, BigDecimal amount) {
        return new JournalLine(account, null, amount);
    }

    public JournalLine reversed() {
        return new JournalLine(account, credit, debit);
    }
}
