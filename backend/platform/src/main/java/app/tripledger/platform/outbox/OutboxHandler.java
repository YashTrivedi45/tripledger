package app.tripledger.platform.outbox;

import java.util.Set;

/**
 * Reacts to committed events (CDI beans are discovered automatically). Delivery is at-least-once: a handler may see
 * the same event again after a crash or a failure in another handler, so it must be idempotent.
 */
public interface OutboxHandler {

    Set<String> types();

    void handle(OutboxEvent event);
}
