package app.tripledger.platform.mongo;

import com.mongodb.client.ClientSession;
import com.mongodb.client.FindIterable;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.FindOneAndReplaceOptions;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.result.DeleteResult;
import com.mongodb.client.result.UpdateResult;
import java.util.ArrayList;
import java.util.List;
import org.bson.conversions.Bson;
import org.jboss.logging.Logger;

/**
 * Every MongoDB read and write in the application goes through these helpers, so it uses the session of the
 * {@link MongoTransactional} transaction running on this thread (and reads its own uncommitted writes). Outside a
 * transaction they run as single operations.
 */
public final class MongoTx {

    private static final Logger LOG = Logger.getLogger(MongoTx.class);
    private static final ThreadLocal<State> STATE = new ThreadLocal<>();

    private MongoTx() {}

    private static final class State {
        final ClientSession session;
        final List<Runnable> afterCommit = new ArrayList<>();

        State(ClientSession session) {
            this.session = session;
        }
    }

    /** The session of the transaction on this thread, or {@code null}. */
    public static ClientSession current() {
        State s = STATE.get();
        return s == null ? null : s.session;
    }

    public static boolean inTransaction() {
        return STATE.get() != null;
    }

    /** Runs {@code action} once the current transaction has committed; immediately if there is none. */
    public static void afterCommit(Runnable action) {
        State s = STATE.get();
        if (s == null) {
            runSafely(action);
        } else {
            s.afterCommit.add(action);
        }
    }

    static void begin(ClientSession session) {
        STATE.set(new State(session));
    }

    static void resetAttempt() {
        State s = STATE.get();
        if (s != null) {
            s.afterCommit.clear();
        }
    }

    static List<Runnable> end() {
        State s = STATE.get();
        return s == null ? List.of() : List.copyOf(s.afterCommit);
    }

    static void clear() {
        STATE.remove();
    }

    static void runSafely(Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            LOG.error("After-commit action failed", e);
        }
    }

    // ---- operations ----

    public static <T> FindIterable<T> find(MongoCollection<T> c, Bson filter) {
        ClientSession s = current();
        return s == null ? c.find(filter) : c.find(s, filter);
    }

    public static <T> T findOne(MongoCollection<T> c, Bson filter) {
        return find(c, filter).limit(1).first();
    }

    public static <T> List<T> list(MongoCollection<T> c, Bson filter, Bson sort) {
        FindIterable<T> it = find(c, filter);
        if (sort != null) {
            it = it.sort(sort);
        }
        return it.into(new ArrayList<>());
    }

    public static <T> void insert(MongoCollection<T> c, T document) {
        ClientSession s = current();
        if (s == null) {
            c.insertOne(document);
        } else {
            c.insertOne(s, document);
        }
    }

    public static <T> T findOneAndUpdate(MongoCollection<T> c, Bson filter, Bson update) {
        return findOneAndUpdate(c, filter, update, false);
    }

    /** Applies the update and returns the document after it, or {@code null} if nothing matched. */
    public static <T> T findOneAndUpdate(MongoCollection<T> c, Bson filter, Bson update, boolean upsert) {
        var options = new FindOneAndUpdateOptions()
                .returnDocument(ReturnDocument.AFTER)
                .upsert(upsert);
        ClientSession s = current();
        return s == null ? c.findOneAndUpdate(filter, update, options) : c.findOneAndUpdate(s, filter, update, options);
    }

    public static <T> T findOneAndReplace(MongoCollection<T> c, Bson filter, T replacement) {
        var options = new FindOneAndReplaceOptions().returnDocument(ReturnDocument.AFTER);
        ClientSession s = current();
        return s == null
                ? c.findOneAndReplace(filter, replacement, options)
                : c.findOneAndReplace(s, filter, replacement, options);
    }

    public static UpdateResult updateOne(MongoCollection<?> c, Bson filter, Bson update) {
        ClientSession s = current();
        return s == null ? c.updateOne(filter, update) : c.updateOne(s, filter, update);
    }

    public static UpdateResult updateMany(MongoCollection<?> c, Bson filter, Bson update) {
        ClientSession s = current();
        return s == null ? c.updateMany(filter, update) : c.updateMany(s, filter, update);
    }

    public static DeleteResult deleteOne(MongoCollection<?> c, Bson filter) {
        ClientSession s = current();
        return s == null ? c.deleteOne(filter) : c.deleteOne(s, filter);
    }

    /** For personal data only (account deletion). Financial and audit records are never deleted. */
    public static DeleteResult deleteMany(MongoCollection<?> c, Bson filter) {
        ClientSession s = current();
        return s == null ? c.deleteMany(filter) : c.deleteMany(s, filter);
    }

    public static long count(MongoCollection<?> c, Bson filter) {
        ClientSession s = current();
        return s == null ? c.countDocuments(filter) : c.countDocuments(s, filter);
    }
}
