package app.tripledger.finance.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Collection;

/** Money amounts in the finance domain: {@link BigDecimal} with exactly two decimal places, never rounded silently. */
public final class Amounts {

    public static final int SCALE = 2;
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);
    public static final BigDecimal PAISA = new BigDecimal("0.01");

    private Amounts() {}

    /** Normalizes to scale 2; rejects more than two decimal places. */
    public static BigDecimal of(BigDecimal value) {
        if (value == null) {
            throw new FinanceRuleException("amount-required", "amount", "Amount is required");
        }
        try {
            BigDecimal v = value.setScale(SCALE, RoundingMode.UNNECESSARY);
            return v.signum() == 0 ? ZERO : v;
        } catch (ArithmeticException e) {
            throw new FinanceRuleException("amount-precision", "amount", "Amounts can have at most 2 decimal places");
        }
    }

    public static BigDecimal of(String value) {
        return of(new BigDecimal(value));
    }

    public static BigDecimal positive(BigDecimal value, String field) {
        BigDecimal v = of(value);
        if (v.signum() <= 0) {
            throw new FinanceRuleException("amount-not-positive", field, "Amount must be greater than zero");
        }
        return v;
    }

    public static BigDecimal sum(Collection<BigDecimal> values) {
        return values.stream().reduce(ZERO, BigDecimal::add);
    }

    /** Paise as an exact long. */
    public static long toMinor(BigDecimal v) {
        return v.movePointRight(SCALE).longValueExact();
    }

    public static BigDecimal ofMinor(long minor) {
        return BigDecimal.valueOf(minor, SCALE);
    }
}
