package app.tripledger.identity.infrastructure;

import app.tripledger.identity.application.User;
import app.tripledger.identity.application.UserRepository;
import app.tripledger.platform.mongo.MongoErrors;
import io.quarkus.mongodb.panache.PanacheMongoRepositoryBase;
import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;
import org.bson.types.ObjectId;

@ApplicationScoped
class MongoUserRepository implements UserRepository {

    /** Panache access to the collection; kept separate so its method names don't clash with the port. */
    @ApplicationScoped
    static class Documents implements PanacheMongoRepositoryBase<UserDocument, ObjectId> {}

    private final Documents documents;

    MongoUserRepository(Documents documents) {
        this.documents = documents;
    }

    @Override
    public Optional<User> findById(ObjectId id) {
        return documents.findByIdOptional(id).map(MongoUserRepository::toUser);
    }

    @Override
    public Optional<User> findByEmail(String normalizedEmail) {
        return documents.find("email", normalizedEmail).firstResultOptional().map(MongoUserRepository::toUser);
    }

    @Override
    public User insert(User user) {
        UserDocument doc = toDocument(user);
        doc.id = new ObjectId();
        try {
            documents.persist(doc);
        } catch (RuntimeException e) {
            throw translate(e);
        }
        return toUser(doc);
    }

    @Override
    public User update(User user) {
        UserDocument doc = toDocument(user);
        try {
            documents.update(doc);
        } catch (RuntimeException e) {
            throw translate(e);
        }
        return toUser(doc);
    }

    private static RuntimeException translate(RuntimeException e) {
        return MongoErrors.duplicateKey(e)
                .<RuntimeException>map(msg -> new DuplicateUserException(msg.contains("ux_phone") ? "phone" : "email"))
                .orElse(e);
    }

    static User toUser(UserDocument d) {
        return new User(
                d.id,
                d.email,
                d.phone,
                d.passwordHash,
                d.displayName,
                d.upiVpa,
                User.Status.valueOf(d.status),
                d.createdAt,
                d.updatedAt);
    }

    static UserDocument toDocument(User u) {
        UserDocument d = new UserDocument();
        d.id = u.id();
        d.email = u.email();
        d.phone = u.phone();
        d.passwordHash = u.passwordHash();
        d.displayName = u.displayName();
        d.upiVpa = u.upiVpa();
        d.status = u.status().name();
        d.createdAt = u.createdAt();
        d.updatedAt = u.updatedAt();
        return d;
    }
}
