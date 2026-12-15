package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.util.List;
import java.util.Objects;

/**
 * A balanced set of ledger lines (double entry: Σ debits = Σ credits). {@code reversedType} is the type of the
 * journal a REVERSAL cancels, so totals can subtract it from the right figure.
 */
public record Journal(JournalType type, JournalType reversedType, List<JournalLine> lines) {

    public Journal {
        Objects.requireNonNull(type, "type");
        lines = List.copyOf(lines);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("A journal needs lines");
        }
        if ((type == JournalType.REVERSAL) != (reversedType != null)) {
            throw new IllegalArgumentException("Only reversals name the type they reverse");
        }
        BigDecimal debits = Amounts.sum(lines.stream().map(JournalLine::debit).toList());
        BigDecimal credits = Amounts.sum(lines.stream().map(JournalLine::credit).toList());
        if (debits.compareTo(credits) != 0) {
            throw new IllegalStateException("Unbalanced journal: debits " + debits + " ≠ credits " + credits);
        }
    }

    public Journal(JournalType type, List<JournalLine> lines) {
        this(type, null, lines);
    }

    public BigDecimal total() {
        return Amounts.sum(lines.stream().map(JournalLine::debit).toList());
    }

    /** The journal that cancels this one. */
    public Journal reversal() {
        if (type == JournalType.REVERSAL) {
            throw new IllegalStateException("A reversal cannot be reversed; post a new journal instead");
        }
        return new Journal(
                JournalType.REVERSAL,
                type,
                lines.stream().map(JournalLine::reversed).toList());
    }

    /** The type whose figures this journal counts towards, with its sign (+1, or −1 for a reversal). */
    public JournalType effectiveType() {
        return type == JournalType.REVERSAL ? reversedType : type;
    }

    public int sign() {
        return type == JournalType.REVERSAL ? -1 : 1;
    }
}
