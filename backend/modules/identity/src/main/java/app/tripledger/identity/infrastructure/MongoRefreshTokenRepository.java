package app.tripledger.identity.infrastructure;

import app.tripledger.identity.application.RefreshTokenRepository;
import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Updates;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoRefreshTokenRepository implements RefreshTokenRepository {

    private final MongoCollection<RefreshTokenDocument> tokens;

    MongoRefreshTokenRepository(Collections collections) {
        this.tokens = collections.of(RefreshTokenDocument.class);
    }

    @Override
    public void insert(ObjectId userId, ObjectId familyId, String tokenHash, Instant createdAt, Instant expiresAt) {
        RefreshTokenDocument d = new RefreshTokenDocument();
        d.id = new ObjectId();
        d.userId = userId;
        d.familyId = familyId;
        d.tokenHash = tokenHash;
        d.createdAt = createdAt;
        d.expiresAt = expiresAt;
        MongoTx.insert(tokens, d);
    }

    @Override
    public Optional<StoredToken> consume(String tokenHash, Instant now) {
        RefreshTokenDocument d = MongoTx.findOneAndUpdate(
                tokens,
                Filters.and(
                        Filters.eq("tokenHash", tokenHash),
                        Filters.eq("usedAt", null),
                        Filters.eq("revokedAt", null),
                        Filters.gt("expiresAt", now)),
                Updates.set("usedAt", now));
        return Optional.ofNullable(d).map(MongoRefreshTokenRepository::toStored);
    }

    @Override
    public Optional<StoredToken> findByHash(String tokenHash) {
        return Optional.ofNullable(MongoTx.findOne(tokens, Filters.eq("tokenHash", tokenHash)))
                .map(MongoRefreshTokenRepository::toStored);
    }

    @Override
    public void revokeFamily(ObjectId familyId, Instant now) {
        MongoTx.updateMany(
                tokens,
                Filters.and(Filters.eq("familyId", familyId), Filters.eq("revokedAt", null)),
                Updates.set("revokedAt", now));
    }

    @Override
    public void revokeAllForUser(ObjectId userId, Instant now) {
        MongoTx.updateMany(
                tokens,
                Filters.and(Filters.eq("userId", userId), Filters.eq("revokedAt", null)),
                Updates.set("revokedAt", now));
    }

    @Override
    public void revokeAllForUserExcept(ObjectId userId, ObjectId keepFamilyId, Instant now) {
        MongoTx.updateMany(
                tokens,
                Filters.and(
                        Filters.eq("userId", userId),
                        Filters.ne("familyId", keepFamilyId),
                        Filters.eq("revokedAt", null)),
                Updates.set("revokedAt", now));
    }

    private static StoredToken toStored(RefreshTokenDocument d) {
        return new StoredToken(d.id, d.userId, d.familyId, d.tokenHash, d.expiresAt, d.usedAt, d.revokedAt);
    }
}
