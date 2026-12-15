package app.tripledger.identity.domain;

import java.util.Optional;

/**
 * Password rules (NIST SP 800-63B style): length matters, composition rules do not. Breached-password screening can
 * be added here later.
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 10;
    public static final int MAX_LENGTH = 128;

    private PasswordPolicy() {}

    /** Returns a user-facing reason when the password is not acceptable. */
    public static Optional<String> violation(String password, String email) {
        if (password == null || password.codePointCount(0, password.length()) < MIN_LENGTH) {
            return Optional.of("Password must be at least " + MIN_LENGTH + " characters");
        }
        if (password.length() > MAX_LENGTH) {
            return Optional.of("Password must be at most " + MAX_LENGTH + " characters");
        }
        if (password.isBlank()) {
            return Optional.of("Password must not be blank");
        }
        if (email != null && password.equalsIgnoreCase(email)) {
            return Optional.of("Password must not be your email address");
        }
        return Optional.empty();
    }
}
