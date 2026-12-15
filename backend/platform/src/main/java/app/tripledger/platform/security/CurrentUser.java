package app.tripledger.platform.security;

import app.tripledger.platform.error.ApiException;
import app.tripledger.platform.error.ErrorCode;
import jakarta.enterprise.context.RequestScoped;
import jakarta.inject.Inject;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.jwt.JsonWebToken;

/**
 * The authenticated caller of the current request, derived from the verified access token. Group roles are
 * deliberately not in the token (they change); they are resolved per request by the group module.
 */
@RequestScoped
public class CurrentUser {

    /** Custom claim carrying the session (refresh-token family) id. */
    public static final String SESSION_CLAIM = "sid";

    @Inject
    JsonWebToken jwt;

    public boolean isAuthenticated() {
        return jwt != null && jwt.getSubject() != null && ObjectId.isValid(jwt.getSubject());
    }

    public ObjectId userId() {
        if (!isAuthenticated()) {
            throw new ApiException(ErrorCode.UNAUTHORIZED, "Authentication required");
        }
        return new ObjectId(jwt.getSubject());
    }

    public String sessionId() {
        userId();
        return jwt.getClaim(SESSION_CLAIM);
    }
}
