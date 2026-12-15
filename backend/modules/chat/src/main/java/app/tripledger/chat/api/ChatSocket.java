package app.tripledger.chat.api;

import app.tripledger.chat.application.ChatService;
import app.tripledger.group.application.GroupAccessService;
import app.tripledger.platform.error.ApiException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.websockets.next.CloseReason;
import io.quarkus.websockets.next.OnClose;
import io.quarkus.websockets.next.OnOpen;
import io.quarkus.websockets.next.OnTextMessage;
import io.quarkus.websockets.next.WebSocket;
import io.quarkus.websockets.next.WebSocketConnection;
import io.smallrye.common.annotation.Blocking;
import io.smallrye.jwt.auth.principal.JWTParser;
import io.smallrye.jwt.auth.principal.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.jwt.JsonWebToken;

/**
 * Real-time delivery (docs/ARCHITECTURE.md §8.10). Messages are sent over REST; this socket only delivers.
 *
 * <p>Protocol, JSON text frames. Client: {@code auth {token}} (first, and again after each token refresh),
 * {@code subscribe {groupId, afterRev?}}, {@code unsubscribe {groupId}}, {@code typing {groupId}}, {@code ping}.
 * Server: {@code ready}, {@code sync {groupId, messages, rev, hasMore}}, {@code resync.required {groupId}},
 * {@code message.created|updated|deleted {groupId, message}}, {@code members.changed {groupId}},
 * {@code typing {groupId, memberId}}, {@code group.removed {groupId}}, {@code auth.expired}, {@code error}, {@code pong}.
 */
@WebSocket(path = "/ws")
public class ChatSocket {

    static final Duration TYPING_INTERVAL = Duration.ofSeconds(2);

    private final RealtimeHub hub;
    private final JWTParser jwtParser;
    private final GroupAccessService access;
    private final ChatService chat;
    private final ObjectMapper mapper;
    private final Clock clock;

    ChatSocket(
            RealtimeHub hub,
            JWTParser jwtParser,
            GroupAccessService access,
            ChatService chat,
            ObjectMapper mapper,
            Clock clock) {
        this.hub = hub;
        this.jwtParser = jwtParser;
        this.access = access;
        this.chat = chat;
        this.mapper = mapper;
        this.clock = clock;
    }

    @OnOpen
    void onOpen(WebSocketConnection connection) {
        hub.opened(connection);
    }

    @OnClose
    void onClose(WebSocketConnection connection) {
        hub.closed(connection);
    }

    @OnTextMessage
    @Blocking
    void onMessage(String text, WebSocketConnection connection) {
        RealtimeHub.Client client = hub.get(connection);
        if (client == null) {
            return;
        }
        JsonNode msg;
        try {
            msg = mapper.readTree(text);
        } catch (Exception e) {
            error(client, null, "malformed", "Frames must be JSON objects");
            return;
        }
        String type = msg.path("type").asText("");
        if (type.equals("auth")) {
            authenticate(client, msg.path("token").asText(null));
            return;
        }
        if (!client.isAuthenticated()) {
            connection
                    .close(new CloseReason(RealtimeHub.CLOSE_UNAUTHENTICATED, "authenticate first"))
                    .subscribe()
                    .with(ok -> {}, err -> {});
            return;
        }
        switch (type) {
            case "subscribe" -> subscribe(client, msg);
            case "unsubscribe" -> groupId(client, msg).ifPresent(g -> hub.unsubscribe(client, g));
            case "typing" -> typing(client, msg);
            case "ping" -> hub.send(client, Map.of("type", "pong"));
            default -> error(client, null, "unknown-type", "Unknown frame type");
        }
    }

    private void authenticate(RealtimeHub.Client client, String token) {
        JsonWebToken jwt;
        try {
            jwt = token == null ? null : jwtParser.parse(token);
        } catch (ParseException e) {
            jwt = null;
        }
        if (jwt == null || jwt.getSubject() == null || !ObjectId.isValid(jwt.getSubject())) {
            client.connection
                    .close(new CloseReason(RealtimeHub.CLOSE_UNAUTHENTICATED, "invalid token"))
                    .subscribe()
                    .with(ok -> {}, err -> {});
            return;
        }
        ObjectId userId = new ObjectId(jwt.getSubject());
        if (client.userId != null && !client.userId.equals(userId)) {
            error(client, null, "user-mismatch", "A connection belongs to one user");
            return;
        }
        client.userId = userId;
        client.tokenExpiresAt = Instant.ofEpochSecond(jwt.getExpirationTime());
        hub.send(client, Map.of("type", "ready", "userId", userId.toHexString()));
    }

    private void subscribe(RealtimeHub.Client client, JsonNode msg) {
        var groupId = groupId(client, msg);
        if (groupId.isEmpty()) {
            return;
        }
        GroupAccessService.MemberContext ctx;
        try {
            ctx = access.requireMember(groupId.get(), client.userId);
        } catch (ApiException e) {
            error(client, groupId.get().toHexString(), "not-found", "Group not found");
            return;
        }
        // Subscribe first, then replay: a message committed in between arrives twice, never zero times.
        hub.subscribe(client, ctx.groupId(), ctx.memberId());
        long afterRev = msg.path("afterRev").asLong(-1);
        if (afterRev < 0) {
            hub.send(
                    client,
                    event(
                            "sync",
                            ctx.groupId(),
                            Map.of(
                                    "messages",
                                    java.util.List.of(),
                                    "rev",
                                    chat.history(ctx, null, 1).rev(),
                                    "hasMore",
                                    false)));
            return;
        }
        var page = chat.changes(ctx, afterRev, ChatService.MAX_SYNC);
        if (page.hasMore()) {
            hub.send(client, event("resync.required", ctx.groupId(), Map.of()));
            return;
        }
        hub.send(
                client,
                event(
                        "sync",
                        ctx.groupId(),
                        Map.of(
                                "messages",
                                        page.messages().stream()
                                                .map(MessageResponse::from)
                                                .toList(),
                                "rev", page.rev(),
                                "hasMore", false)));
    }

    private void typing(RealtimeHub.Client client, JsonNode msg) {
        groupId(client, msg).ifPresent(groupId -> {
            ObjectId memberId = client.subscriptions.get(groupId);
            Instant now = Instant.now(clock);
            if (memberId == null || client.lastTypingAt.plus(TYPING_INTERVAL).isAfter(now)) {
                return;
            }
            client.lastTypingAt = now;
            hub.broadcast(groupId, event("typing", groupId, Map.of("memberId", memberId.toHexString())), client.userId);
        });
    }

    private java.util.Optional<ObjectId> groupId(RealtimeHub.Client client, JsonNode msg) {
        String raw = msg.path("groupId").asText(null);
        if (raw == null || !ObjectId.isValid(raw)) {
            error(client, raw, "not-found", "Group not found");
            return java.util.Optional.empty();
        }
        return java.util.Optional.of(new ObjectId(raw));
    }

    private void error(RealtimeHub.Client client, String groupId, String code, String message) {
        Map<String, Object> e = new HashMap<>();
        e.put("type", "error");
        e.put("code", code);
        e.put("message", message);
        if (groupId != null) {
            e.put("groupId", groupId);
        }
        hub.send(client, e);
    }

    static Map<String, Object> event(String type, ObjectId groupId, Map<String, Object> fields) {
        Map<String, Object> e = new HashMap<>(fields);
        e.put("type", type);
        e.put("groupId", groupId.toHexString());
        return e;
    }
}
