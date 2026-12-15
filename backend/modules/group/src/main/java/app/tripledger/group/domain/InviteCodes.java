package app.tripledger.group.domain;

import java.security.SecureRandom;
import java.util.Locale;

/**
 * Invite codes: 10 characters of Crockford base32 (no I, L, O, U), about 50 bits of entropy, displayed as
 * {@code XXXXX-XXXXX}. Input is normalized so users can type them loosely.
 */
public final class InviteCodes {

    public static final int LENGTH = 10;
    private static final String ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private InviteCodes() {}

    public static String generate() {
        StringBuilder sb = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    /** Upper-cases, removes separators and maps look-alike letters; returns {@code null} if not a valid code. */
    public static String normalize(String input) {
        if (input == null) {
            return null;
        }
        String code = input.toUpperCase(Locale.ROOT)
                .replaceAll("[\\s-]", "")
                .replace('O', '0')
                .replace('I', '1')
                .replace('L', '1');
        if (code.length() != LENGTH) {
            return null;
        }
        for (char c : code.toCharArray()) {
            if (ALPHABET.indexOf(c) < 0) {
                return null;
            }
        }
        return code;
    }

    public static String display(String code) {
        return code.substring(0, LENGTH / 2) + "-" + code.substring(LENGTH / 2);
    }
}
