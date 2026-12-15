package app.tripledger.platform.money;

import java.util.Currency;

/** Thrown when two {@link Money} values of different currencies are combined. */
public class CurrencyMismatchException extends IllegalArgumentException {

    private static final long serialVersionUID = 1L;

    public CurrencyMismatchException(Currency left, Currency right) {
        super("Currency mismatch: " + left.getCurrencyCode() + " vs " + right.getCurrencyCode());
    }
}
