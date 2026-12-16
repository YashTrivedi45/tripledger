package app.tripledger.platform.mongo;

import jakarta.interceptor.InterceptorBinding;
import java.lang.annotation.ElementType;
import java.lang.annotation.Inherited;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Runs the method in a MongoDB multi-document transaction (or joins the one already running on this thread).
 *
 * <p>Follows the driver's {@code ClientSession.withTransaction} rules, with jittered backoff between attempts: the
 * method is re-run automatically on transient conflicts (e.g. two people joining the same group at once), and a
 * failed commit is reported to the caller as an exception. The method must therefore have no side effects outside MongoDB; register those with
 * {@link MongoTx#afterCommit(Runnable)}.
 *
 * <p>We do not use JTA {@code @Transactional} for MongoDB: Quarkus Panache commits the Mongo transaction in a JTA
 * {@code afterCompletion} callback, where commit failures are swallowed and the caller would see success for data
 * that was never saved (docs/phases/PHASE-4.md).
 */
@Inherited
@InterceptorBinding
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.TYPE})
public @interface MongoTransactional {}
