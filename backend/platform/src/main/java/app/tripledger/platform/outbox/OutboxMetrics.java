package app.tripledger.platform.outbox;

import app.tripledger.platform.mongo.Collections;
import app.tripledger.platform.mongo.MongoTx;
import com.mongodb.client.MongoCollection;
import com.mongodb.client.model.Filters;
import com.mongodb.client.model.Sorts;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.quarkus.runtime.Startup;
import io.quarkus.scheduler.Scheduled;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.jboss.logging.Logger;

/**
 * Outbox health as metrics, refreshed every 30 s (not on each scrape):
 *
 * <ul>
 *   <li>{@code tripledger.outbox.pending}: events waiting to be handled (chat fan-out, pushes, chat system
 *       messages);
 *   <li>{@code tripledger.outbox.oldest.pending.seconds}: how long the oldest has waited. Above a few minutes the
 *       dispatcher is stuck or a handler keeps failing;
 *   <li>{@code tripledger.outbox.failed}: events parked after the last retry. Any value above 0 needs a look
 *       (runbook: outbox).
 * </ul>
 */
@Startup // registers its gauges when the server starts, not on first use
@ApplicationScoped
public class OutboxMetrics {

    private static final Logger LOG = Logger.getLogger(OutboxMetrics.class);

    private final MongoCollection<OutboxEventDocument> events;
    private final Clock clock;
    private final AtomicLong pending = new AtomicLong();
    private final AtomicLong oldestSeconds = new AtomicLong();
    private final AtomicLong failed = new AtomicLong();

    OutboxMetrics(Collections collections, Clock clock, MeterRegistry registry) {
        this.events = collections.of(OutboxEventDocument.class);
        this.clock = clock;
        Gauge.builder("tripledger.outbox.pending", pending, AtomicLong::get)
                .description("Outbox events waiting to be handled")
                .register(registry);
        Gauge.builder("tripledger.outbox.oldest.pending.seconds", oldestSeconds, AtomicLong::get)
                .description("Age of the oldest waiting outbox event")
                .baseUnit("seconds")
                .register(registry);
        Gauge.builder("tripledger.outbox.failed", failed, AtomicLong::get)
                .description("Outbox events parked as FAILED after their last retry")
                .register(registry);
    }

    @Scheduled(every = "30s", delayed = "5s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void refresh() {
        try {
            var waiting = Filters.in("status", OutboxEventDocument.PENDING, OutboxEventDocument.PROCESSING);
            pending.set(MongoTx.count(events, waiting));
            OutboxEventDocument oldest = MongoTx.find(events, waiting)
                    .sort(Sorts.ascending("_id"))
                    .limit(1)
                    .first();
            oldestSeconds.set(
                    oldest == null
                            ? 0
                            : Math.max(
                                    0,
                                    Duration.between(oldest.createdAt, Instant.now(clock))
                                            .toSeconds()));
            failed.set(MongoTx.count(events, Filters.eq("status", OutboxEventDocument.FAILED)));
        } catch (RuntimeException e) {
            LOG.warn("Could not refresh outbox metrics", e);
        }
    }
}
