package app.tripledger.identity.domain;

import java.util.regex.Pattern;

/** Validation of profile fields shared by registration and profile updates. */
public final class ProfileRules {

    /** E.164, e.g. +919876543210. */
    public static final Pattern PHONE = Pattern.compile("^\\+[1-9]\\d{7,14}$");

    /** UPI virtual payment address, e.g. kedar@okaxis. */
    public static final Pattern UPI_VPA = Pattern.compile("^[a-zA-Z0-9.\\-_]{2,256}@[a-zA-Z][a-zA-Z0-9.\\-]{1,64}$");

    public static final int DISPLAY_NAME_MAX = 60;

    private ProfileRules() {}

    /** Collapses whitespace; returns {@code null} if empty or too long. */
    public static String normalizeDisplayName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = raw.strip().replaceAll("\\s+", " ");
        return name.isEmpty() || name.length() > DISPLAY_NAME_MAX ? null : name;
    }
}
