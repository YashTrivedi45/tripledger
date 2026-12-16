package app.tripledger.identity.application;

import java.time.Instant;
import org.bson.types.ObjectId;

/** A registered user as seen by the identity use cases. */
public record User(
        ObjectId id,
        String email,
        String phone,
        String passwordHash,
        String displayName,
        String upiVpa,
        Status status,
        Instant createdAt,
        Instant updatedAt) {

    public enum Status {
        ACTIVE,
        DISABLED,
        /** The person deleted their account: an anonymous tombstone, see {@code AccountService}. */
        DELETED
    }

    public boolean isActive() {
        return status == Status.ACTIVE;
    }
}
