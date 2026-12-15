package app.tripledger.identity.domain;

import java.util.Locale;
import java.util.regex.Pattern;

/** Email normalization and a deliberately simple syntax check (deliverability is out of scope). */
public final class EmailAddress {

    private static final Pattern FORMAT = Pattern.compile("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s]{2,}$");

    private EmailAddress() {}

    /** Trims and lower-cases; returns {@code null} if the result is not a plausible email address. */
    public static String normalize(String raw) {
        if (raw == null) {
            return null;
        }
        String email = raw.trim().toLowerCase(Locale.ROOT);
        return email.length() <= 254 && FORMAT.matcher(email).matches() ? email : null;
    }
}
