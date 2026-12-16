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
 *
 * <p>Key rotation: with {@code tripledger.auth.jwt-key-id} set, tokens carry that {@code kid} in their header, and the
 * verification key location may be a JWKS holding several public keys; the one with the token's {@code kid} is used.
 * To rotate, publish a JWKS with the old and the new key, switch the signing key and key id, and drop the old key
 * after one access-token lifetime (docs/runbooks/key-rotation.md).
 */
@ApplicationScoped
class JwtAccessTokenIssuer implements AccessTokenIssuer {

    private final String issuer;
    private final Duration lifetime;
    private final String keyId;

    JwtAccessTokenIssuer(
            @ConfigProperty(name = "mp.jwt.verify.issuer") String issuer,
            @ConfigProperty(name = "tripledger.auth.access-token-lifetime", defaultValue = "PT15M") Duration lifetime,
            @ConfigProperty(name = "tripledger.auth.jwt-key-id") java.util.Optional<String> keyId) {
        this.keyId = keyId.filter(k -> !k.isBlank()).orElse(null);
        this.issuer = issuer;
        this.lifetime = lifetime;
    }

    @Override
    public String issue(ObjectId userId, String email, ObjectId sessionId) {
        var claims = Jwt.issuer(issuer)
                .subject(userId.toHexString())
                .upn(email)
                .groups(Set.of("user"))
                .claim(CurrentUser.SESSION_CLAIM, sessionId.toHexString())
                .claim("jti", UUID.randomUUID().toString())
                .expiresIn(lifetime);
        return keyId == null ? claims.sign() : claims.jws().keyId(keyId).sign();
    }

    @Override
    public Duration lifetime() {
        return lifetime;
    }
}
