package app.tripledger.platform.mongo;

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

@MongoTransactional
@Interceptor
@Priority(Interceptor.Priority.PLATFORM_BEFORE + 200)
class MongoTransactionInterceptor {

    private static final TransactionOptions OPTIONS = TransactionOptions.builder()
            .readConcern(ReadConcern.SNAPSHOT)
            .writeConcern(WriteConcern.MAJORITY)
            .readPreference(ReadPreference.primary())
            .build();

    private final MongoClient client;

    MongoTransactionInterceptor(MongoClient client) {
        this.client = client;
    }

    @AroundInvoke
    Object around(InvocationContext ic) throws Exception {
        if (MongoTx.current() != null) {
            return ic.proceed(); // join the enclosing transaction
        }
        try (ClientSession session = client.startSession()) {
            MongoTx.begin(session);
            try {
                Object result = session.withTransaction(
                        () -> {
                            MongoTx.resetAttempt(); // a retried attempt starts with no pending callbacks
                            try {
                                return ic.proceed();
                            } catch (RuntimeException e) {
                                throw e;
                            } catch (Exception e) {
                                throw new CheckedException(e);
                            }
                        },
                        OPTIONS);
                MongoTx.end().forEach(MongoTx::runSafely);
                return result;
            } catch (CheckedException e) {
                throw (Exception) e.getCause();
            } finally {
                MongoTx.clear();
            }
        }
    }

    /** Carries a checked exception through {@code withTransaction}'s functional interface. */
    private static final class CheckedException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        CheckedException(Exception cause) {
            super(cause);
        }
    }
}
