package app.tripledger.platform.mongo;

import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.result.UpdateResult;
import io.quarkus.mongodb.panache.runtime.JavaMongoOperations;
import org.bson.conversions.Bson;

/**
 * Runs raw driver operations inside the current {@code @Transactional} MongoDB session, if there is one. Panache's
 * own methods join the transaction automatically; direct {@code mongoCollection()} calls do not, so atomic
 * operations ({@code findOneAndUpdate}, conditional updates) must go through here to be rolled back with the rest.
 */
public final class MongoTx {

    private MongoTx() {}

    /** The session of the active transaction for this entity's client, or {@code null} outside a transaction. */
    public static ClientSession session(Class<?> entityClass) {
        return JavaMongoOperations.INSTANCE.getSession(entityClass);
    }

    public static <T> T findOneAndUpdate(MongoCollection<T> coll, Class<?> entity, Bson filter, Bson update) {
        FindOneAndUpdateOptions after = new FindOneAndUpdateOptions().returnDocument(ReturnDocument.AFTER);
        ClientSession s = session(entity);
        return s == null
                ? coll.findOneAndUpdate(filter, update, after)
                : coll.findOneAndUpdate(s, filter, update, after);
    }

    public static <T> T findOneAndReplace(MongoCollection<T> coll, Class<?> entity, Bson filter, T replacement) {
        var after = new com.mongodb.client.model.FindOneAndReplaceOptions().returnDocument(ReturnDocument.AFTER);
        ClientSession s = session(entity);
        return s == null
                ? coll.findOneAndReplace(filter, replacement, after)
                : coll.findOneAndReplace(s, filter, replacement, after);
    }

    public static UpdateResult updateOne(MongoCollection<?> coll, Class<?> entity, Bson filter, Bson update) {
        ClientSession s = session(entity);
        return s == null ? coll.updateOne(filter, update) : coll.updateOne(s, filter, update);
    }

    public static long count(MongoCollection<?> coll, Class<?> entity, Bson filter) {
        ClientSession s = session(entity);
        return s == null ? coll.countDocuments(filter) : coll.countDocuments(s, filter);
    }
}
