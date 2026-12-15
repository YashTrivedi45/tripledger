package app.tripledger.identity.application;

import app.tripledger.identity.domain.EmailAddress;
import app.tripledger.identity.domain.PasswordPolicy;
import app.tripledger.identity.domain.ProfileRules;
import app.tripledger.platform.audit.AuditWriter;
import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.ratelimit.RateLimiter;
import io.smallrye.config.ConfigMapping;
import io.smallrye.config.WithDefault;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Registration, login, token refresh and logout.
 *
 * <p>Sessions: a login creates a refresh-token <em>family</em> (= session id, carried in the access token as
 * {@code sid}). Each refresh consumes the presented token and issues a new one in the same family. Presenting an
 * already-used token is treated as theft: the whole family is revoked and the user must sign in again.
 */
@ApplicationScoped
public class AuthService {

    private static final Logger LOG = Logger.getLogger(AuthService.class);
    private static final String INVALID_CREDENTIALS = "Email or password is incorrect";
    private static final String INVALID_SESSION = "Your session has expired. Please sign in again.";

    private final UserRepository users;
    private final RefreshTokenRepository refreshTokens;
    private final PasswordHasher hasher;
    private final AccessTokenIssuer accessTokens;
    private final AuditWriter audit;
    private final RateLimiter rateLimiter;
    private final Clock clock;
    private final Duration refreshLifetime;
    private final Limits limits;
    /** Verified against when the email is unknown, so response time does not reveal registered emails. */
    private final String dummyHash;

    AuthService(
            UserRepository users,
            RefreshTokenRepository refreshTokens,
            PasswordHasher hasher,
            AccessTokenIssuer accessTokens,
            AuditWriter audit,
            RateLimiter rateLimiter,
            Clock clock,
            @ConfigProperty(name = "tripledger.auth.refresh-token-lifetime", defaultValue = "P30D")
                    Duration refreshLifetime,
            Limits limits) {
        this.users = users;
        this.refreshTokens = refreshTokens;
        this.hasher = hasher;
        this.accessTokens = accessTokens;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.clock = clock;
        this.refreshLifetime = refreshLifetime;
        this.limits = limits;
        this.dummyHash = hasher.hash("timing-equalization-" + new ObjectId());
    }

    /** Brute-force protection limits (configurable so tests and load tests can raise per-IP limits). */
    @ConfigMapping(prefix = "tripledger.auth.limits")
    public interface Limits {
        @WithDefault("10")
        int registrationsPerIpPerHour();

        @WithDefault("50")
        int loginsPerIpPer15Min();

        @WithDefault("10")
        int loginsPerEmailPer15Min();
    }

    public record RegisterCommand(String email, String password, String displayName, String phone) {}

    /** A signed-in session: short-lived access token plus a rotating refresh token. */
    public record Session(User user, String accessToken, long expiresInSeconds, String refreshToken) {}

    @MongoTransactional
    public Session register(RegisterCommand cmd, String clientIp) {
        rateLimiter.check("register-ip:" + clientIp, limits.registrationsPerIpPerHour(), Duration.ofHours(1));

        String email = EmailAddress.normalize(cmd.email());
        if (email == null) {
            throw ApiException.invalid("email", "Enter a valid email address");
        }
        PasswordPolicy.violation(cmd.password(), email).ifPresent(msg -> {
            throw ApiException.invalid("password", msg);
        });
        String displayName = ProfileRules.normalizeDisplayName(cmd.displayName());
        if (displayName == null) {
            throw ApiException.invalid(
                    "displayName", "Enter a name of 1-" + ProfileRules.DISPLAY_NAME_MAX + " characters");
        }
        String phone = blankToNull(cmd.phone());
        if (phone != null && !ProfileRules.PHONE.matcher(phone).matches()) {
            throw ApiException.invalid("phone", "Use international format, e.g. +919876543210");
        }

        Instant now = Instant.now(clock);
        User created;
        try {
            created = users.insert(new User(
                    null, email, phone, hasher.hash(cmd.password()), displayName, null, User.Status.ACTIVE, now, now));
        } catch (UserRepository.DuplicateUserException e) {
            throw new ApiException(
                    ErrorCode.CONFLICT,
                    "email".equals(e.field())
                            ? "An account with this email already exists"
                            : "This phone number is already registered",
                    Map.of("field", e.field()));
        }
        audit.record(new AuditWriter.Entry(null, created.id(), null, "USER_REGISTERED", "user", created.id(), null));
        return startSession(created);
    }

    public Session login(String rawEmail, String password, String clientIp) {
        String email = EmailAddress.normalize(rawEmail);
        String emailKey = "login:" + (email == null ? String.valueOf(rawEmail) : email);
        rateLimiter.check("login-ip:" + clientIp, limits.loginsPerIpPer15Min(), Duration.ofMinutes(15));
        rateLimiter.check(emailKey, limits.loginsPerEmailPer15Min(), Duration.ofMinutes(15));

        Optional<User> found = email == null ? Optional.empty() : users.findByEmail(email);
        String hash = found.map(User::passwordHash).orElse(dummyHash);
        boolean passwordOk = password != null && hasher.verify(password, hash);
        if (found.isEmpty() || !passwordOk || !found.get().isActive()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, INVALID_CREDENTIALS);
        }
        rateLimiter.reset(emailKey);

        User user = found.get();
        if (hasher.needsRehash(user.passwordHash())) {
            user = users.update(withPasswordHash(user, hasher.hash(password)));
        }
        return startSession(user);
    }

    public Session refresh(String refreshToken) {
        if (refreshToken == null || !refreshToken.startsWith(OpaqueTokens.REFRESH_PREFIX)) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, INVALID_SESSION);
        }
        Instant now = Instant.now(clock);
        String hash = OpaqueTokens.sha256(refreshToken);
        Optional<RefreshTokenRepository.StoredToken> consumed = refreshTokens.consume(hash, now);
        if (consumed.isEmpty()) {
            refreshTokens.findByHash(hash).ifPresent(t -> {
                if (t.usedAt() != null && t.revokedAt() == null) {
                    LOG.warnf("Refresh token reuse detected; revoking session %s of user %s", t.familyId(), t.userId());
                    refreshTokens.revokeFamily(t.familyId(), now);
                }
            });
            throw new ApiException(ErrorCode.UNAUTHORIZED, INVALID_SESSION);
        }
        RefreshTokenRepository.StoredToken token = consumed.get();
        User user = users.findById(token.userId())
                .filter(User::isActive)
                .orElseThrow(() -> new ApiException(ErrorCode.UNAUTHORIZED, INVALID_SESSION));
        return issue(user, token.familyId(), now);
    }

    /** Ends the session the refresh token belongs to. Unknown tokens are ignored (logout is idempotent). */
    public void logout(String refreshToken) {
        if (refreshToken == null) {
            return;
        }
        refreshTokens
                .findByHash(OpaqueTokens.sha256(refreshToken))
                .ifPresent(t -> refreshTokens.revokeFamily(t.familyId(), Instant.now(clock)));
    }

    public void logoutEverywhere(ObjectId userId) {
        refreshTokens.revokeAllForUser(userId, Instant.now(clock));
    }

    /** Changes the password and signs out every other session. */
    @MongoTransactional
    public void changePassword(ObjectId userId, String sessionId, String currentPassword, String newPassword) {
        User user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        if (currentPassword == null || !hasher.verify(currentPassword, user.passwordHash())) {
            throw ApiException.invalid("currentPassword", "Current password is incorrect");
        }
        PasswordPolicy.violation(newPassword, user.email()).ifPresent(msg -> {
            throw ApiException.invalid("newPassword", msg);
        });
        users.update(withPasswordHash(user, hasher.hash(newPassword)));
        Instant now = Instant.now(clock);
        if (sessionId != null && ObjectId.isValid(sessionId)) {
            refreshTokens.revokeAllForUserExcept(userId, new ObjectId(sessionId), now);
        } else {
            refreshTokens.revokeAllForUser(userId, now);
        }
        audit.record(new AuditWriter.Entry(null, userId, null, "PASSWORD_CHANGED", "user", userId, null));
    }

    private Session startSession(User user) {
        return issue(user, new ObjectId(), Instant.now(clock));
    }

    private Session issue(User user, ObjectId familyId, Instant now) {
        String refresh = OpaqueTokens.newRefreshToken();
        refreshTokens.insert(user.id(), familyId, OpaqueTokens.sha256(refresh), now, now.plus(refreshLifetime));
        String access = accessTokens.issue(user.id(), user.email(), familyId);
        return new Session(user, access, accessTokens.lifetime().toSeconds(), refresh);
    }

    private User withPasswordHash(User u, String hash) {
        return new User(
                u.id(),
                u.email(),
                u.phone(),
                hash,
                u.displayName(),
                u.upiVpa(),
                u.status(),
                u.createdAt(),
                Instant.now(clock));
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
