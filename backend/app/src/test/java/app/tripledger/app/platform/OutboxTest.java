package app.tripledger.app.platform;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import app.tripledger.platform.mongo.MongoTransactional;
import app.tripledger.platform.outbox.OutboxEvent;
import app.tripledger.platform.outbox.OutboxHandler;
import app.tripledger.platform.outbox.OutboxPublisher;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.awaitility.Awaitility;
import org.junit.jupiter.api.Test;

@QuarkusTest
class OutboxTest {

    @Inject
    Producer producer;

    @Inject
    RecordingHandler handler;

    @Test
    void committedEventsAreDeliveredAndRolledBackOnesNever() {
        String committed = "ok-" + System.nanoTime();
        String rolledBack = "rb-" + System.nanoTime();

        producer.publish(committed);
        assertThatThrownBy(() -> producer.publishThenFail(rolledBack)).isInstanceOf(IllegalStateException.class);

        Awaitility.await().atMost(Duration.ofSeconds(5)).until(() -> handler.saw(committed));
        // Give the dispatcher time to (wrongly) deliver the rolled-back event if it existed.
        Awaitility.await().pollDelay(Duration.ofMillis(500)).until(() -> true);
        assertThat(handler.saw(rolledBack)).isFalse();
    }

    @Test
    void failingHandlersAreRetried() {
        String id = "flaky-" + System.nanoTime();
        handler.failTimes(id, 2);
        producer.publish(id);
        Awaitility.await().atMost(Duration.ofSeconds(10)).until(() -> handler.saw(id));
        assertThat(handler.failuresLeft(id)).isZero();
    }

    @ApplicationScoped
    static class Producer {
        @Inject
        OutboxPublisher outbox;

        @MongoTransactional
        void publish(String id) {
            outbox.publish(null, "test.ping", Map.of("id", id));
        }

        @MongoTransactional
        void publishThenFail(String id) {
            outbox.publish(null, "test.ping", Map.of("id", id));
            throw new IllegalStateException("simulated failure after publishing");
        }
    }

    /** Accessed only through methods: fields read through a CDI client proxy are not the bean's fields. */
    @ApplicationScoped
    static class RecordingHandler implements OutboxHandler {
        private final List<String> seen = new CopyOnWriteArrayList<>();
        private final Map<String, AtomicInteger> failures = new ConcurrentHashMap<>();

        boolean saw(String id) {
            return seen.contains(id);
        }

        void failTimes(String id, int times) {
            failures.put(id, new AtomicInteger(times));
        }

        int failuresLeft(String id) {
            return failures.get(id).get();
        }

        @Override
        public Set<String> types() {
            return Set.of("test.ping");
        }

        @Override
        public void handle(OutboxEvent event) {
            String id = event.string("id");
            AtomicInteger left = failures.get(id);
            if (left != null && left.getAndUpdate(n -> Math.max(0, n - 1)) > 0) {
                throw new IllegalStateException("simulated handler failure");
            }
            seen.add(id);
        }
    }
}
