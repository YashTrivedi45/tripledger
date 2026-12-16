package app.tripledger.payment.domain;

import java.math.BigDecimal;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * UPI deep links (NPCI "upi://pay" format) that any UPI app opens prefilled. A link only fills in the payment form:
 * the payer still approves it in their own app with their own PIN, which never touches TripLedger.
 */
public final class Upi {

    /** name@handle, e.g. kedar@okaxis. */
    private static final Pattern VPA = Pattern.compile("^[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z][a-zA-Z0-9.\\-]{1,64}$");

    /** The 12-digit reference (UTR / RRN) a UPI app shows after a successful payment. */
    private static final Pattern UTR = Pattern.compile("^\\d{12}$");

    private static final int NOTE_MAX = 50;
    private static final int NAME_MAX = 50;

    private Upi() {}

    /** The canonical form (trimmed, lower case), or null if it is not a UPI ID. */
    public static String normalizeVpa(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim();
        return VPA.matcher(v).matches() ? v.toLowerCase(Locale.ROOT) : null;
    }

    /** Digits only (spaces dropped), or null if it is not a 12-digit UTR. */
    public static String normalizeUtr(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.replaceAll("\\s", "");
        return UTR.matcher(v).matches() ? v : null;
    }

    /**
     * {@code upi://pay?pa=…&pn=…&am=…&cu=INR&tn=…&tr=…}. {@code tr} is our reference for this payment; {@code tn} is
     * the note the payee sees.
     */
    public static String payLink(String vpa, String payeeName, BigDecimal amount, String note, String txnRef) {
        return "upi://pay?pa=" + enc(vpa)
                + "&pn=" + enc(clean(payeeName, NAME_MAX))
                + "&am=" + amount.setScale(2).toPlainString()
                + "&cu=INR"
                + "&tn=" + enc(clean(note, NOTE_MAX))
                + "&tr=" + enc(txnRef);
    }

    /** Letters, digits, spaces and a little punctuation only: some UPI apps reject anything else. */
    static String clean(String s, int max) {
        String c = s == null
                ? ""
                : s.replaceAll("[^A-Za-z0-9 .,\\-]", " ")
                        .replaceAll("\\s+", " ")
                        .trim();
        return c.length() > max ? c.substring(0, max).trim() : c;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }
}
