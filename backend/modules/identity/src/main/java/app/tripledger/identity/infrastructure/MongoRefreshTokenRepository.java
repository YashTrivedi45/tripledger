package app.tripledger.identity.infrastructure;

import app.tripledger.identity.application.RefreshTokenRepository;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Updates;
import io.quarkus.mongodb.panache.PanacheMongoRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Instant;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoRefreshTokenRepository
        implements RefreshTokenRepository, PanacheMongoRepositoryBase<RefreshTokenDocument, ObjectId> {

    @Override
    public void insert(ObjectId userId, ObjectId familyId, String tokenHash, Instant createdAt, Instant expiresAt) {
        RefreshTokenDocument d = new RefreshTokenDocument();
        d.id = new ObjectId();
        d.userId = userId;
        d.familyId = familyId;
        d.tokenHash = tokenHash;
        d.createdAt = createdAt;
        d.expiresAt = expiresAt;
        persist(d);
    }

    @Override
    public Optional<StoredToken> consume(String tokenHash, Instant now) {
        RefreshTokenDocument d = mongoCollection()
                .findOneAndUpdate(
                        Filters.and(
                                Filters.eq("tokenHash", tokenHash),
                                Filters.eq("usedAt", null),
                                Filters.eq("revokedAt", null),
                                Filters.gt("expiresAt", now)),
                        Updates.set("usedAt", now),
                        new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER));
        return Optional.ofNullable(d).map(MongoRefreshTokenRepository::toStored);
    }

    @Override
    public Optional<StoredToken> findByHash(String tokenHash) {
        return find("tokenHash", tokenHash).firstResultOptional().map(MongoRefreshTokenRepository::toStored);
    }

    @Override
    public void revokeFamily(ObjectId familyId, Instant now) {
        mongoCollection()
                .updateMany(
                        Filters.and(Filters.eq("familyId", familyId), Filters.eq("revokedAt", null)),
                        Updates.set("revokedAt", now));
    }

    @Override
    public void revokeAllForUser(ObjectId userId, Instant now) {
        mongoCollection()
                .updateMany(
                        Filters.and(Filters.eq("userId", userId), Filters.eq("revokedAt", null)),
                        Updates.set("revokedAt", now));
    }

    @Override
    public void revokeAllForUserExcept(ObjectId userId, ObjectId keepFamilyId, Instant now) {
        mongoCollection()
                .updateMany(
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
