package app.tripledger.platform.mongo;

import com.mongodb.MongoException;
import com.mongodb.MongoServerException;
import java.util.Optional;

/** Helpers for interpreting MongoDB errors, which may be wrapped (e.g. inside transactions). */
public final class MongoErrors {

    private static final int DUPLICATE_KEY = 11000;

    private MongoErrors() {}

    /** If {@code e} (or a cause) is a duplicate-key error, returns the server message (which names the index). */
    public static Optional<String> duplicateKey(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof MongoServerException mse && mse.getCode() == DUPLICATE_KEY) {
                return Optional.ofNullable(mse.getMessage()).or(() -> Optional.of(""));
            }
        }
        return Optional.empty();
    }

    /**
     * An error that makes the enclosing {@link MongoTransactional} transaction start again from the beginning: for a
     * race lost to a concurrent transaction (e.g. a unique index), where a fresh attempt will read the winner's data.
     */
    public static RuntimeException retryTransaction(String reason, Throwable cause) {
        MongoException e = new MongoException("Concurrent update, retrying: " + reason, cause);
        e.addLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL);
        return e;
    }
}
