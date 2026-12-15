package app.tripledger.identity.application;

import jakarta.enterprise.context.ApplicationScoped;
import java.util.Optional;
import org.bson.types.ObjectId;

/**
 * Read-only view of users for other modules (e.g. the group module needs a joining user's display name). Never
 * exposes credentials.
 */
@ApplicationScoped
public class UserDirectory {

    public record UserSummary(ObjectId id, String displayName, String upiVpa) {}

    private final UserRepository users;

    UserDirectory(UserRepository users) {
        this.users = users;
    }

    public Optional<UserSummary> find(ObjectId userId) {
        return users.findById(userId)
                .filter(User::isActive)
                .map(u -> new UserSummary(u.id(), u.displayName(), u.upiVpa()));
    }
}
