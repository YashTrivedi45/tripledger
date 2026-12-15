package app.tripledger.identity.application;

import java.time.Instant;
import java.util.Optional;
import org.bson.types.ObjectId;

/** Persistence port for refresh tokens. Only SHA-256 hashes of tokens are stored. */
public interface RefreshTokenRepository {

    record StoredToken(
            ObjectId id,
            ObjectId userId,
            ObjectId familyId,
            String tokenHash,
            Instant expiresAt,
            Instant usedAt,
            Instant revokedAt) {}

    void insert(ObjectId userId, ObjectId familyId, String tokenHash, Instant createdAt, Instant expiresAt);

    /**
     * Atomically marks a valid (unused, unrevoked, unexpired) token as used and returns it. Returns empty if no
     * token with this hash is currently valid.
     */
    Optional<StoredToken> consume(String tokenHash, Instant now);

    Optional<StoredToken> findByHash(String tokenHash);

    void revokeFamily(ObjectId familyId, Instant now);

    void revokeAllForUser(ObjectId userId, Instant now);

    void revokeAllForUserExcept(ObjectId userId, ObjectId keepFamilyId, Instant now);
}
