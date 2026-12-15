package app.tripledger.identity.application;

/** Password hashing port. Implementations must be slow, salted and constant-time in verification. */
public interface PasswordHasher {

    String hash(String password);

    boolean verify(String password, String encodedHash);

    /** True when the stored hash uses weaker parameters than the current ones and should be upgraded. */
    boolean needsRehash(String encodedHash);
}
