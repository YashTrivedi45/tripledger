package app.tripledger.platform.outbox;

import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.FindOneAndUpdateOptions;
import com.mongodb.client.model.ReturnDocument;
import com.mongodb.client.model.Sorts;
import com.mongodb.client.model.Updates;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.ShutdownEvent;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Observes;
import jakarta.enterprise.inject.Instance;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * Hands committed outbox events to their handlers, oldest first, on a single background thread. Woken right after
 * each commit and also polled periodically (and after restarts) so nothing is lost. Events are claimed with a lease,
 * so several API instances can run dispatchers safely. Failed events are retried with exponential backoff and parked
 * as FAILED after {@code maxAttempts}.
 */
@ApplicationScoped
public class OutboxDispatcher {

    private static final Logger LOG = Logger.getLogger(OutboxDispatcher.class);
    private static final int BATCH = 200;
    private static final Duration LEASE = Duration.ofSeconds(60);

    private final MongoCollection<OutboxEventDocument> events;
    private final Instance<OutboxHandler> handlers;
    private final Clock clock;
    private final Duration retryBase;
    private final int maxAttempts;
    private final MeterRegistry registry;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "outbox-dispatcher");
        t.setDaemon(true);
        return t;
    });
    private final AtomicBoolean queued = new AtomicBoolean();

    OutboxDispatcher(
            Collections collections,
            Instance<OutboxHandler> handlers,
            Clock clock,
            @ConfigProperty(name = "tripledger.outbox.retry-base", defaultValue = "PT2S") Duration retryBase,
            @ConfigProperty(name = "tripledger.outbox.max-attempts", defaultValue = "10") int maxAttempts,
            MeterRegistry registry) {
        this.registry = registry;
        this.events = collections.of(OutboxEventDocument.class);
        this.handlers = handlers;
        this.clock = clock;
        this.retryBase = retryBase;
        this.maxAttempts = maxAttempts;
    }

    /** Schedules a drain soon; calls while one is already queued are coalesced. */
    public void wakeUp() {
        if (queued.compareAndSet(false, true)) {
            worker.execute(() -> {
                queued.set(false);
                drain();
            });
        }
    }

    @Scheduled(
            every = "${tripledger.outbox.poll-interval:2s}",
            concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void poll() {
        wakeUp();
    }

    void onShutdown(@Observes ShutdownEvent event) {
        worker.shutdownNow();
    }

    /** Processes everything that is due. Runs only on the dispatcher thread. */
    void drain() {
        try {
            for (int i = 0; i < BATCH; i++) {
                OutboxEventDocument claimed = claimNext();
                if (claimed == null) {
                    return;
                }
                process(claimed);
            }
            wakeUp(); // more may be waiting
        } catch (RuntimeException e) {
            LOG.error("Outbox drain failed; will retry on next poll", e);
        }
    }

    private OutboxEventDocument claimNext() {
        Instant now = Instant.now(clock);
        return events.findOneAndUpdate(
                Filters.or(
                        Filters.and(Filters.eq("status", OutboxEventDocument.PENDING), Filters.lte("availableAt", now)),
                        Filters.and(
                                Filters.eq("status", OutboxEventDocument.PROCESSING), Filters.lt("leaseUntil", now))),
                Updates.combine(
                        Updates.set("status", OutboxEventDocument.PROCESSING),
                        Updates.set("leaseUntil", now.plus(LEASE)),
                        Updates.inc("attempts", 1)),
                new FindOneAndUpdateOptions().sort(Sorts.ascending("_id")).returnDocument(ReturnDocument.AFTER));
    }

    private void process(OutboxEventDocument d) {
        OutboxEvent event = new OutboxEvent(d.id, d.groupId, d.type, d.payload, d.createdAt);
        List<OutboxHandler> interested =
                handlers.stream().filter(h -> h.types().contains(d.type)).toList();
        try {
            for (OutboxHandler h : interested) {
                h.handle(event);
            }
            MongoTx.updateOne(
                    events,
                    Filters.eq("_id", d.id),
                    Updates.combine(
                            Updates.set("status", OutboxEventDocument.DONE),
                            Updates.set("processedAt", Instant.now(clock)),
                            Updates.unset("leaseUntil")));
            count(d.type, "done");
        } catch (RuntimeException e) {
            boolean giveUp = d.attempts >= maxAttempts;
            long backoffMillis = retryBase.toMillis() * (1L << Math.min(d.attempts - 1, 10));
            if (giveUp) {
                LOG.errorf(e, "Outbox event %s (%s) failed %d times; parked as FAILED", d.id, d.type, d.attempts);
            } else {
                LOG.warnf(e, "Outbox event %s (%s) failed (attempt %d); retrying", d.id, d.type, d.attempts);
            }
            MongoTx.updateOne(
                    events,
                    Filters.eq("_id", d.id),
                    Updates.combine(
                            Updates.set("status", giveUp ? OutboxEventDocument.FAILED : OutboxEventDocument.PENDING),
                            Updates.set("availableAt", Instant.now(clock).plusMillis(backoffMillis)),
                            Updates.set("lastError", String.valueOf(e.getMessage())),
                            Updates.unset("leaseUntil")));
            count(d.type, giveUp ? "failed" : "retry");
        }
    }

    /** {@code tripledger.outbox.handled{type, result=done|retry|failed}}. Event types are a small fixed set. */
    private void count(String type, String result) {
        registry.counter("tripledger.outbox.handled", "type", String.valueOf(type), "result", result)
                .increment();
    }
}
