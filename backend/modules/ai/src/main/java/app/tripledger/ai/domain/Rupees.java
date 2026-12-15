package app.tripledger.ai.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** "₹5,000.00" with Indian digit grouping for INR; "USD 12.50" otherwise. For questions shown in chat. */
public final class Rupees {

    private Rupees() {}

    public static String format(BigDecimal amount, String currency) {
        String fixed = amount.abs().setScale(2, RoundingMode.HALF_EVEN).toPlainString();
        String[] parts = fixed.split("\\.");
        String digits = parts[0];
        String grouped;
        if ("INR".equals(currency)) {
            if (digits.length() <= 3) {
                grouped = digits;
            } else {
                String last3 = digits.substring(digits.length() - 3);
                String rest = digits.substring(0, digits.length() - 3).replaceAll("\\B(?=(\\d{2})+(?!\\d))", ",");
                grouped = rest + "," + last3;
            }
        } else {
            grouped = digits.replaceAll("\\B(?=(\\d{3})+(?!\\d))", ",");
        }
        String sign = amount.signum() < 0 ? "-" : "";
        String symbol = "INR".equals(currency) ? "₹" : currency + " ";
        return sign + symbol + grouped + "." + parts[1];
    }
}
