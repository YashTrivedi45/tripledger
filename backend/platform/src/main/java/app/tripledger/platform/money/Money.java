package app.tripledger.platform.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;
import java.util.Objects;

/**
 * Immutable monetary amount with a fixed scale of 2 (paise / cents).
 *
 * <p>All money in TripLedger flows through this type. It never accepts {@code double} or {@code float}, never rounds
 * silently, and refuses to combine amounts of different currencies. Values with more than two fractional digits are
 * rejected; callers that genuinely need rounding (e.g. percentage splits) must do it explicitly and distribute any
 * remainder themselves.
 */
public final class Money implements Comparable<Money> {

    public static final int SCALE = 2;

    private final BigDecimal amount;
    private final Currency currency;

    private Money(BigDecimal amount, Currency currency) {
        this.amount = amount;
        this.currency = currency;
    }

    /** Creates a money value; {@code amount} must have at most two fractional digits. */
    public static Money of(BigDecimal amount, Currency currency) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        BigDecimal normalized;
        try {
            normalized = amount.setScale(SCALE, RoundingMode.UNNECESSARY);
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Money supports at most " + SCALE + " decimal places: " + amount, e);
        }
        if (normalized.signum() == 0) {
            normalized = BigDecimal.ZERO.setScale(SCALE); // avoid "-0.00"
        }
        return new Money(normalized, currency);
    }

    /** Parses a decimal string such as {@code "5000"} or {@code "357.14"}. */
    public static Money of(String amount, String currencyCode) {
        Objects.requireNonNull(amount, "amount");
        return of(new BigDecimal(amount.trim()), Currency.getInstance(currencyCode));
    }

    public static Money zero(Currency currency) {
        return of(BigDecimal.ZERO, currency);
    }

    /** Creates money from an integer number of minor units (e.g. paise). */
    public static Money ofMinor(long minorUnits, Currency currency) {
        return of(BigDecimal.valueOf(minorUnits, SCALE), currency);
    }

    public BigDecimal amount() {
        return amount;
    }

    public Currency currency() {
        return currency;
    }

    /** Amount in minor units (paise), exact. */
    public long toMinor() {
        return amount.movePointRight(SCALE).longValueExact();
    }

    public Money plus(Money other) {
        requireSameCurrency(other);
        return of(amount.add(other.amount), currency);
    }

    public Money minus(Money other) {
        requireSameCurrency(other);
        return of(amount.subtract(other.amount), currency);
    }

    public Money negate() {
        return of(amount.negate(), currency);
    }

    public Money abs() {
        return amount.signum() < 0 ? negate() : this;
    }

    public Money min(Money other) {
        return compareTo(other) <= 0 ? this : other;
    }

    public Money max(Money other) {
        return compareTo(other) >= 0 ? this : other;
    }

    public boolean isZero() {
        return amount.signum() == 0;
    }

    public boolean isPositive() {
        return amount.signum() > 0;
    }

    public boolean isNegative() {
        return amount.signum() < 0;
    }

    @Override
    public int compareTo(Money other) {
        requireSameCurrency(other);
        return amount.compareTo(other.amount);
    }

    private void requireSameCurrency(Money other) {
        Objects.requireNonNull(other, "other");
        if (!currency.equals(other.currency)) {
            throw new CurrencyMismatchException(currency, other.currency);
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Money that)) {
            return false;
        }
        // scale is always SCALE, so BigDecimal.equals is safe here
        return amount.equals(that.amount) && currency.equals(that.currency);
    }

    @Override
    public int hashCode() {
        return Objects.hash(amount, currency);
    }

    /** Plain representation for logs and debugging, e.g. {@code INR 5000.00}. */
    @Override
    public String toString() {
        return currency.getCurrencyCode() + " " + amount.toPlainString();
    }
}
