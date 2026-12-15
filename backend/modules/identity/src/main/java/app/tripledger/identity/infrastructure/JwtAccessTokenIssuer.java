package app.tripledger.identity.infrastructure;

import app.tripledger.identity.application.AccessTokenIssuer;
import app.tripledger.platform.security.CurrentUser;
import io.smallrye.jwt.build.Jwt;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;

/**
 * Signs RS256 access tokens with the key configured by {@code smallrye.jwt.sign.key.location}. Verification uses
 * {@code mp.jwt.verify.publickey.location} and {@code mp.jwt.verify.issuer}.
 */
@ApplicationScoped
class JwtAccessTokenIssuer implements AccessTokenIssuer {

    private final String issuer;
    private final Duration lifetime;

    JwtAccessTokenIssuer(
            @ConfigProperty(name = "mp.jwt.verify.issuer") String issuer,
            @ConfigProperty(name = "tripledger.auth.access-token-lifetime", defaultValue = "PT15M") Duration lifetime) {
        this.issuer = issuer;
        this.lifetime = lifetime;
    }

    @Override
    public String issue(ObjectId userId, String email, ObjectId sessionId) {
        return Jwt.issuer(issuer)
                .subject(userId.toHexString())
                .upn(email)
                .groups(Set.of("user"))
                .claim(CurrentUser.SESSION_CLAIM, sessionId.toHexString())
                .claim("jti", UUID.randomUUID().toString())
                .expiresIn(lifetime)
                .sign();
    }

    @Override
    public Duration lifetime() {
        return lifetime;
    }
}
