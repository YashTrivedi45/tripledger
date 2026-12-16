package app.tripledger.platform.mongo;

import com.mongodb.MongoException;
import com.mongodb.MongoExecutionTimeoutException;
import com.mongodb.ReadConcern;
import com.mongodb.ReadPreference;
import com.mongodb.TransactionOptions;
import com.mongodb.WriteConcern;
import com.mongodb.client.ClientSession;
import com.mongodb.client.MongoClient;
import jakarta.annotation.Priority;
import jakarta.interceptor.AroundInvoke;
import jakarta.interceptor.Interceptor;
import jakarta.interceptor.InvocationContext;
import java.time.Duration;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;
import org.bson.types.ObjectId;

@MongoTransactional
@Interceptor
@Priority(Interceptor.Priority.PLATFORM_BEFORE + 200)
class MongoTransactionInterceptor {

    private static final TransactionOptions OPTIONS = TransactionOptions.builder()
            .readConcern(ReadConcern.SNAPSHOT)
            .writeConcern(WriteConcern.MAJORITY)
            .readPreference(ReadPreference.primary())
            .build();

    /** Same total budget idea as the driver's (120 s), kept below typical client and proxy timeouts. */
    private static final Duration RETRY_LIMIT = Duration.ofSeconds(20);

    private static final long BASE_BACKOFF_MS = 5;
    private static final long MAX_BACKOFF_MS = 250;

    private final MongoClient client;

    MongoTransactionInterceptor(MongoClient client) {
        this.client = client;
    }

    @AroundInvoke
    Object around(InvocationContext ic) throws Exception {
        if (MongoTx.current() != null) {
            return ic.proceed(); // join the enclosing transaction
        }
        ReentrantLock groupLock = GroupWriteLocks.acquire(groupOf(ic.getParameters()));
        try (ClientSession session = client.startSession()) {
            MongoTx.begin(session);
            Object result;
            try {
                result = runWithRetries(session, ic);
            } catch (Exception e) {
                MongoTx.clear();
                throw e;
            } finally {
                if (groupLock != null) {
                    groupLock.unlock(); // committed or given up: the next writer for this group can start
                }
            }
            try {
                MongoTx.end().forEach(MongoTx::runSafely);
                return result;
            } finally {
                MongoTx.clear();
            }
        }
    }

    private static ObjectId groupOf(Object[] parameters) {
        if (parameters != null) {
            for (Object p : parameters) {
                if (p instanceof GroupScoped g) {
                    return g.groupId();
                }
            }
        }
        return null;
    }

    /**
     * The driver's {@code withTransaction} rules (retry the whole body on TransientTransactionError, retry the commit
     * on UnknownTransactionCommitResult), plus jittered exponential backoff between attempts. The driver retries at
     * once; with several people posting to the same trip, every posting takes the group's ledger sequence, so
     * immediate retries collide again and again (Phase 10 load test: p95 8.6 s for 10 concurrent writers).
     */
    private Object runWithRetries(ClientSession session, InvocationContext ic) throws Exception {
        long deadline = System.nanoTime() + RETRY_LIMIT.toNanos();
        for (int attempt = 1; ; attempt++) {
            session.startTransaction(OPTIONS);
            MongoTx.resetAttempt(); // a retried attempt starts with no pending callbacks
            Object result;
            try {
                result = ic.proceed();
            } catch (Exception e) {
                if (session.hasActiveTransaction()) {
                    session.abortTransaction();
                }
                if (isTransient(e) && System.nanoTime() < deadline) {
                    backoff(attempt);
                    continue;
                }
                throw e;
            }
            try {
                commit(session, deadline);
                return result;
            } catch (MongoException e) {
                if (e.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL) && System.nanoTime() < deadline) {
                    backoff(attempt);
                    continue;
                }
                throw e;
            }
        }
    }

    private static void commit(ClientSession session, long deadline) {
        while (true) {
            try {
                session.commitTransaction();
                return;
            } catch (MongoException e) {
                boolean unknown = e.hasErrorLabel(MongoException.UNKNOWN_TRANSACTION_COMMIT_RESULT_LABEL)
                        && !(e instanceof MongoExecutionTimeoutException);
                if (!unknown || System.nanoTime() >= deadline) {
                    throw e;
                }
                // The commit may or may not have applied: committing again is safe and tells us which.
            }
        }
    }

    private static boolean isTransient(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            if (t instanceof MongoException m && m.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL)) {
                return true;
            }
        }
        return false;
    }

    private static void backoff(int attempt) {
        long capMs = Math.min(MAX_BACKOFF_MS, BASE_BACKOFF_MS << Math.min(attempt - 1, 10));
        long sleepMs = ThreadLocalRandom.current().nextLong(capMs / 2, capMs + 1); // jitter spreads the retries
        try {
            Thread.sleep(sleepMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MongoException("Interrupted while waiting to retry a transaction", e);
        }
    }
}
