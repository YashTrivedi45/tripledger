package app.tripledger.identity.infrastructure;

import io.quarkus.mongodb.panache.common.MongoEntity;
import java.time.Instant;
import org.bson.codecs.pojo.annotations.BsonId;
import org.bson.types.ObjectId;

/** A refresh token, stored only as its SHA-256 hash ({@code refresh_tokens}, TTL on {@code expiresAt}). */
@MongoEntity(collection = "refresh_tokens")
public class RefreshTokenDocument {

    @BsonId
    public ObjectId id;

    public ObjectId userId;
    /** Session id: all tokens produced by rotating one login share a family. */
    public ObjectId familyId;

    public String tokenHash;
    public Instant createdAt;
    public Instant expiresAt;
    public Instant usedAt;
    public Instant revokedAt;
}
