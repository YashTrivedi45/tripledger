package app.tripledger.chat.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.scheduler.Scheduled;
import io.quarkus.websockets.next.CloseReason;
import io.quarkus.websockets.next.WebSocketConnection;
import jakarta.enterprise.context.ApplicationScoped;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.bson.types.ObjectId;
import org.jboss.logging.Logger;

/**
 * Open WebSocket connections and their group subscriptions on this API instance. Delivery is best effort: a client
 * that misses something catches up by subscribing again with the last {@code rev} it saw.
 *
 * <p>Running several API instances needs a broker between the outbox and the hubs; see docs/phases/PHASE-4.md.
 */
@ApplicationScoped
public class RealtimeHub {

    static final int CLOSE_UNAUTHENTICATED = 4401;
    static final int CLOSE_TOKEN_EXPIRED = 4403;
    static final Duration AUTH_DEADLINE = Duration.ofSeconds(10);

    private static final Logger LOG = Logger.getLogger(RealtimeHub.class);

    private final Map<String, Client> clients = new ConcurrentHashMap<>();
    private final Map<ObjectId, Set<Client>> byGroup = new ConcurrentHashMap<>();
    private final ObjectMapper mapper;
    private final Clock clock;

    RealtimeHub(ObjectMapper mapper, Clock clock) {
        this.mapper = mapper;
        this.clock = clock;
    }

    /** One open connection. */
    static final class Client {
        final WebSocketConnection connection;
        final Instant openedAt;
        volatile ObjectId userId;
        volatile Instant tokenExpiresAt;
        volatile Instant lastTypingAt = Instant.EPOCH;
        /** groupId → the user's memberId in that group. */
        final Map<ObjectId, ObjectId> subscriptions = new ConcurrentHashMap<>();

        Client(WebSocketConnection connection, Instant openedAt) {
            this.connection = connection;
            this.openedAt = openedAt;
        }

        boolean isAuthenticated() {
            return userId != null;
        }
    }

    Client opened(WebSocketConnection connection) {
        Client c = new Client(connection, Instant.now(clock));
        clients.put(connection.id(), c);
        return c;
    }

    Client get(WebSocketConnection connection) {
        return clients.get(connection.id());
    }

    void closed(WebSocketConnection connection) {
        Client c = clients.remove(connection.id());
        if (c != null) {
            c.subscriptions.keySet().forEach(g -> leave(g, c));
        }
    }

    void subscribe(Client c, ObjectId groupId, ObjectId memberId) {
        c.subscriptions.put(groupId, memberId);
        byGroup.computeIfAbsent(groupId, g -> ConcurrentHashMap.newKeySet()).add(c);
    }

    void unsubscribe(Client c, ObjectId groupId) {
        c.subscriptions.remove(groupId);
        leave(groupId, c);
    }

    private void leave(ObjectId groupId, Client c) {
        byGroup.computeIfPresent(groupId, (g, set) -> {
            set.remove(c);
            return set.isEmpty() ? null : set;
        });
    }

    /** Sends an event to every connection subscribed to the group, except connections of {@code exceptUserId}. */
    public void broadcast(ObjectId groupId, Object event, ObjectId exceptUserId) {
        Set<Client> subscribers = byGroup.get(groupId);
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        String json = toJson(event);
        for (Client c : subscribers) {
            if (exceptUserId == null || !exceptUserId.equals(c.userId)) {
                sendRaw(c, json);
            }
        }
    }

    /** The user lost access to the group: tell their connections and stop delivering. */
    public void revoke(ObjectId groupId, ObjectId userId) {
        Set<Client> subscribers = byGroup.get(groupId);
        if (subscribers == null) {
            return;
        }
        for (Client c : Set.copyOf(subscribers)) {
            if (userId == null || userId.equals(c.userId)) {
                unsubscribe(c, groupId);
                send(c, Map.of("type", "group.removed", "groupId", groupId.toHexString()));
            }
        }
    }

    void send(Client c, Object event) {
        sendRaw(c, toJson(event));
    }

    private void sendRaw(Client c, String json) {
        if (c.tokenExpiresAt != null && Instant.now(clock).isAfter(c.tokenExpiresAt)) {
            expire(c);
            return;
        }
        c.connection.sendText(json).subscribe().with(ok -> {}, err -> LOG.debugf("WebSocket send failed: %s", err));
    }

    private void expire(Client c) {
        c.connection
                .sendText(toJson(Map.of("type", "auth.expired")))
                .chain(() -> c.connection.close(new CloseReason(CLOSE_TOKEN_EXPIRED, "token expired")))
                .subscribe()
                .with(ok -> {}, err -> {});
    }

    /** Closes connections that never authenticated, and those whose access token has expired. */
    @Scheduled(every = "5s", concurrentExecution = Scheduled.ConcurrentExecution.SKIP)
    void sweep() {
        Instant now = Instant.now(clock);
        for (Client c : clients.values()) {
            if (!c.isAuthenticated() && c.openedAt.plus(AUTH_DEADLINE).isBefore(now)) {
                c.connection
                        .close(new CloseReason(CLOSE_UNAUTHENTICATED, "authenticate first"))
                        .subscribe()
                        .with(ok -> {}, err -> {});
            } else if (c.tokenExpiresAt != null && now.isAfter(c.tokenExpiresAt)) {
                expire(c);
            }
        }
    }

    int connectionCount() {
        return clients.size();
    }

    private String toJson(Object event) {
        try {
            return mapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize realtime event", e);
        }
    }
}
