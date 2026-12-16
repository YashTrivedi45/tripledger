package app.tripledger.identity.application;

import app.tripledger.identity.domain.ProfileRules;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import org.bson.types.ObjectId;

/** Reading and updating the signed-in user's own profile. */
@ApplicationScoped
public class ProfileService {

    private final UserRepository users;
    private final Clock clock;

    ProfileService(UserRepository users, Clock clock) {
        this.users = users;
        this.clock = clock;
    }

    /**
     * Partial update: {@code null} leaves a field unchanged; an empty string clears an optional field.
     */
    public record UpdateCommand(String displayName, String phone, String upiVpa) {}

    public User get(ObjectId userId) {
        User u = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        if (u.status() == User.Status.DELETED) {
            // An access token issued before the deletion is still within its 15 minutes: refuse it.
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Authentication required");
        }
        return u;
    }

    public User update(ObjectId userId, UpdateCommand cmd) {
        User u = get(userId);
        String displayName = u.displayName();
        if (cmd.displayName() != null) {
            displayName = ProfileRules.normalizeDisplayName(cmd.displayName());
            if (displayName == null) {
                throw ApiException.invalid(
                        "displayName", "Enter a name of 1-" + ProfileRules.DISPLAY_NAME_MAX + " characters");
            }
        }
        String phone = u.phone();
        if (cmd.phone() != null) {
            phone = cmd.phone().isBlank() ? null : cmd.phone().trim();
            if (phone != null && !ProfileRules.PHONE.matcher(phone).matches()) {
                throw ApiException.invalid("phone", "Use international format, e.g. +919876543210");
            }
        }
        String upi = u.upiVpa();
        if (cmd.upiVpa() != null) {
            upi = cmd.upiVpa().isBlank() ? null : cmd.upiVpa().trim();
            if (upi != null && !ProfileRules.UPI_VPA.matcher(upi).matches()) {
                throw ApiException.invalid("upiVpa", "Enter a UPI ID like name@bank");
            }
        }
        try {
            return users.update(new User(
                    u.id(),
                    u.email(),
                    phone,
                    u.passwordHash(),
                    displayName,
                    upi,
                    u.status(),
                    u.createdAt(),
                    Instant.now(clock)));
        } catch (UserRepository.DuplicateUserException e) {
            throw new ApiException(ErrorCode.CONFLICT, "This phone number is already registered");
        }
    }
}
