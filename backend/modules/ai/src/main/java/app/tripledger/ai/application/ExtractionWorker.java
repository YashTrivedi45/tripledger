package app.tripledger.ai.application;

import io.quarkus.scheduler.Scheduled;
import jakarta.annotation.PreDestroy;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.jboss.logging.Logger;

/**
 * The assistant's own threads. Model calls take seconds, so they run here rather than on the outbox thread that
 * delivers chat messages. A sweeper picks up extractions whose worker died or whose retry is due.
 */
@ApplicationScoped
class ExtractionWorker {

    private static final Logger LOG = Logger.getLogger(ExtractionWorker.class);

    private final ExtractionEngine engine;
    private final ExtractionRepository repo;
    private final Clock clock;
    private final ExecutorService pool;

    ExtractionWorker(
            ExtractionEngine engine,
            ExtractionRepository repo,
            Clock clock,
            @ConfigProperty(name = "tripledger.ai.workers", defaultValue = "2") int workers) {
        this.engine = engine;
        this.repo = repo;
        this.clock = clock;
        AtomicInteger n = new AtomicInteger();
        this.pool = Executors.newFixedThreadPool(Math.max(1, workers), r -> {
            Thread t = new Thread(r, "ai-extraction-" + n.incrementAndGet());
            t.setDaemon(true);
            return t;
        });
    }

    void submit(ObjectId extractionId) {
        try {
            pool.submit(() -> {
                try {
                    engine.process(extractionId);
                } catch (RuntimeException e) {
                    LOG.warnf(e, "Extraction %s stopped; the sweeper will retry it", extractionId);
                }
            });
        } catch (RejectedExecutionException e) {
            LOG.debugf("Worker pool closed; extraction %s left for the sweeper", extractionId);
        }
    }

    @Scheduled(every = "${tripledger.ai.sweep-every:30s}", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void sweep() {
        for (Extraction x : repo.due(Instant.now(clock), 20)) {
            submit(x.id());
        }
    }

    @PreDestroy
    void stop() {
        pool.shutdownNow();
    }
}
