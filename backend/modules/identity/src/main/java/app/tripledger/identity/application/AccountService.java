package app.tripledger.identity.application;

import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.ratelimit.RateLimiter;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.inject.Instance;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bson.types.ObjectId;

/**
 * Deleting one's own account (app-store and DPDP requirement).
 *
 * <p>What goes: email, phone, profile UPI ID, password, every session, registered phones and the notification feed;
 * group-level UPI IDs set for the person. What stays: the person's place in each trip, as a name-only member, with
 * the expenses, contributions, payments, chat messages and audit entries the group needs for its accounts. Nothing
 * financial is deleted or changed. The user record itself stays as an anonymous tombstone so ids keep resolving.
 */
@ApplicationScoped
public class AccountService {

    public static final String DELETED_NAME = "Deleted user";

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordHasher hasher;
    private final Instance<AccountDeletionParticipant> participants;
    private final AuditWriter audit;
    private final RateLimiter rateLimiter;
    private final Clock clock;

    AccountService(
            UserRepository users,
            RefreshTokenRepository refreshTokens,
            PasswordHasher hasher,
            Instance<AccountDeletionParticipant> participants,
            AuditWriter audit,
            RateLimiter rateLimiter,
            Clock clock) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.hasher = hasher;
        this.participants = participants;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
    }

    /** What would stop the account from being deleted now (shown before asking for the password). */
    public List<String> blockers(ObjectId userId) {
        List<String> out = new ArrayList<>();
        for (AccountDeletionParticipant p : ordered()) {
            out.addAll(p.blockers(userId));
        }
        return out;
    }

    @MongoTransactional
    public void delete(ObjectId userId, String password) {
        // Password guessing through this endpoint is limited like logins.
        rateLimiter.check("account-delete:" + userId.toHexString(), 5, Duration.ofMinutes(15));
        User user = users.findById(userId)
                .filter(User::isActive)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, "Authentication required"));
        if (password == null || !hasher.verify(password, user.passwordHash())) {
            throw ApiException.invalid("password", "Password is incorrect");
        }
        List<String> blockers = blockers(userId);
        if (!blockers.isEmpty()) {
            throw new ApiException(
                    ErrorCode.CONFLICT,
                    "Your account cannot be deleted yet: " + String.join(" ", blockers),
                    Map.of("reason", "account-in-use", "blockers", blockers));
        }
        for (AccountDeletionParticipant p : ordered()) {
            p.deleteAccount(userId);
        }
        Instant now = Instant.now(clock);
        users.update(new User(
                user.id(),
                "deleted-" + user.id().toHexString() + "@deleted.invalid",
                null,
                // An unusable hash: nobody knows the random password it was made from.
                hasher.hash(UUID.randomUUID() + UUID.randomUUID().toString()),
                DELETED_NAME,
                null,
                User.Status.DELETED,
                user.createdAt(),
                now));
        refreshTokens.revokeAllForUser(userId, now);
        audit.record(new AuditWriter.Entry(null, userId, null, "ACCOUNT_DELETED", "user", userId, null));
    }

    private List<AccountDeletionParticipant> ordered() {
        return participants.stream()
                .sorted(Comparator.comparingInt(AccountDeletionParticipant::order))
                .toList();
    }
}
