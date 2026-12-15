package app.tripledger.platform.mongo;

import com.mongodb.client.MongoCollection;
import com.mongodb.client.MongoDatabase;
import com.mongodb.client.model.Collation;
import com.mongodb.client.model.CollationStrength;
import com.mongodb.client.model.IndexOptions;
import org.bson.Document;
import org.bson.conversions.Bson;

/**
 * Small helper for idempotent index creation at startup. Each module declares its own indexes next to its
 * collections. (A migration tool can replace this when schema validators are introduced.)
 */
public final class MongoIndexes {

    /** Case- and accent-insensitive comparison, for unique human names. */
    public static final Collation CASE_INSENSITIVE = Collation.builder()
            .locale("en")
            .collationStrength(CollationStrength.SECONDARY)
            .build();

    private MongoIndexes() {}

    public static void ensure(MongoDatabase db, String collection, Bson keys, IndexOptions options) {
        MongoCollection<Document> c = db.getCollection(collection);
        c.createIndex(keys, options);
    }
}
