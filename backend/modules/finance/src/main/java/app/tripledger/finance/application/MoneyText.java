package app.tripledger.finance.application;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.util.Currency;
import java.util.Locale;

/** Formats amounts for chat summaries, e.g. "₹5,000.00" (Indian digit grouping for INR). */
public final class MoneyText {

    private static final Locale INDIA = Locale.of("en", "IN");

    private MoneyText() {}

    public static String format(BigDecimal amount, String currencyCode) {
        Currency currency = Currency.getInstance(currencyCode);
        NumberFormat f = NumberFormat.getCurrencyInstance("INR".equals(currencyCode) ? INDIA : Locale.ENGLISH);
        f.setCurrency(currency);
        f.setMinimumFractionDigits(2);
        f.setMaximumFractionDigits(2);
        return f.format(amount);
    }
}
