package app.tripledger.identity.api;

import app.tripledger.identity.application.User;
import java.time.Instant;

/** The signed-in user's own profile. Never contains credentials. */
public record UserResponse(
        String id, String email, String phone, String displayName, String upiVpa, Instant createdAt) {

    static UserResponse from(User u) {
        return new UserResponse(u.id().toHexString(), u.email(), u.phone(), u.displayName(), u.upiVpa(), u.createdAt());
    }
}
