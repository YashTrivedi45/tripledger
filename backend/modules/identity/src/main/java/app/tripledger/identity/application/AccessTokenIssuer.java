package app.tripledger.identity.application;

import java.time.Duration;
import org.bson.types.ObjectId;

/** Issues signed access tokens (JWT). */
public interface AccessTokenIssuer {

    String issue(ObjectId userId, String email, ObjectId sessionId);

    Duration lifetime();
}
