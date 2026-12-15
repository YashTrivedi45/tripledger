package app.tripledger.platform.id;

import app.tripledger.platform.error.ApiException;
import org.bson.types.ObjectId;

/** Parsing of public identifiers. A malformed id is indistinguishable from a missing resource (404). */
public final class Ids {

    private Ids() {}

    public static ObjectId parse(String raw, String resourceName) {
        if (raw == null || !ObjectId.isValid(raw)) {
            throw ApiException.notFound(resourceName);
        }
        return new ObjectId(raw);
    }
}
