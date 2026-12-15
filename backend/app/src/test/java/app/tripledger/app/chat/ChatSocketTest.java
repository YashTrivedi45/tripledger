package app.tripledger.app.chat;

import static app.tripledger.app.chat.ChatTestSupport.messages;
import static app.tripledger.app.chat.ChatTestSupport.sendOk;
import static org.assertj.core.api.Assertions.assertThat;

import app.tripledger.app.support.TestUsers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.quarkus.test.common.http.TestHTTPResource;
import io.quarkus.test.junit.QuarkusTest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import org.junit.jupiter.api.Test;

/** Phase 4 exit criterion: two devices chat in real time, and a reconnecting device gets what it missed. */
@QuarkusTest
class ChatSocketTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration WAIT = Duration.ofSeconds(10);

    @TestHTTPResource("/ws")
    URI wsHttp;

    @Test
    void twoDevicesChatInRealTimeAndReconnectReplaysMissedChanges() throws Exception {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        ChatTestSupport.join(yash, g, ankit);

        try (var yashPhone = Client.open(uri());
                var ankitPhone = Client.open(uri())) {
            yashPhone.auth(yash);
            ankitPhone.auth(ankit);
            long rev = ChatTestSupport.rev(ankit, g);
            ankitPhone.subscribe(g, rev);
            yashPhone.subscribe(g, ChatTestSupport.rev(yash, g));

            // Yash sends over REST; both phones get it pushed.
            String id = (String) sendOk(yash, g, "Reached the hotel").get("id");
            JsonNode created = ankitPhone.await(e -> type(e, "message.created") && id.equals(msgId(e)));
            assertThat(created.at("/message/text").asText()).isEqualTo("Reached the hotel");
            assertThat(created.at("/groupId").asText()).isEqualTo(g);
            yashPhone.await(e -> type(e, "message.created") && id.equals(msgId(e)));

            // Edits and deletes are pushed too.
            yash.req().body(Map.of("text", "Reached the hotel!")).patch(messages(g) + "/" + id);
            JsonNode updated = ankitPhone.await(e -> type(e, "message.updated") && id.equals(msgId(e)));
            assertThat(updated.at("/message/text").asText()).isEqualTo("Reached the hotel!");
            rev = updated.at("/message/rev").asLong();

            // Typing indicators reach others but not the typist.
            yashPhone.send(Map.of("type", "typing", "groupId", g));
            JsonNode typing = ankitPhone.await(e -> type(e, "typing"));
            assertThat(typing.path("memberId").asText()).isNotBlank();

            ankitPhone.send(Map.of("type", "ping"));
            ankitPhone.await(e -> type(e, "pong"));
        }

        // Ankit's phone is offline while things change.
        long lastSeen = ChatTestSupport.rev(ankit, g);
        String missed = (String) sendOk(yash, g, "Dinner at 9").get("id");
        String edited = (String) sendOk(yash, g, "Pool tomorrow").get("id");
        yash.req().body(Map.of("text", "Pool at 7am")).patch(messages(g) + "/" + edited);
        String removed = (String) sendOk(yash, g, "wrong chat").get("id");
        yash.req().delete(messages(g) + "/" + removed);

        try (var ankitPhone = Client.open(uri())) {
            ankitPhone.auth(ankit);
            ankitPhone.send(Map.of("type", "subscribe", "groupId", g, "afterRev", lastSeen));
            JsonNode sync = ankitPhone.await(e -> type(e, "sync"));
            List<String> ids = new ArrayList<>();
            sync.path("messages").forEach(m -> ids.add(m.path("id").asText()));
            assertThat(ids).containsExactly(missed, edited, removed);
            assertThat(sync.at("/messages/1/text").asText()).isEqualTo("Pool at 7am");
            assertThat(sync.at("/messages/2/deleted").asBoolean()).isTrue();
            assertThat(sync.at("/messages/2/text").isNull()).isTrue();
            assertThat(sync.path("rev").asLong()).isEqualTo(ChatTestSupport.rev(ankit, g));
        }
    }

    @Test
    void outsidersCannotSubscribeAndUnauthenticatedSocketsAreClosed() throws Exception {
        var yash = TestUsers.register("Yash");
        var stranger = TestUsers.register("Stranger");
        String g = ChatTestSupport.createGroup(yash, "Private");

        try (var c = Client.open(uri())) {
            c.send(Map.of("type", "subscribe", "groupId", g));
            assertThat(c.closed.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(4401);
        }
        try (var c = Client.open(uri())) {
            c.send(Map.of("type", "auth", "token", "not-a-jwt"));
            assertThat(c.closed.get(WAIT.toSeconds(), TimeUnit.SECONDS)).isEqualTo(4401);
        }
        try (var c = Client.open(uri())) {
            c.auth(stranger);
            c.send(Map.of("type", "subscribe", "groupId", g));
            JsonNode error = c.await(e -> type(e, "error"));
            assertThat(error.path("code").asText()).isEqualTo("not-found");
            sendOk(yash, g, "secret");
            c.send(Map.of("type", "ping"));
            // Nothing from the group arrives before the pong.
            JsonNode next = c.await(e -> true);
            assertThat(next.path("type").asText()).isEqualTo("pong");
        }
    }

    @Test
    void removedMembersStopReceivingMessages() throws Exception {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        String ankitMember = ChatTestSupport.join(yash, g, ankit);

        try (var ankitPhone = Client.open(uri())) {
            ankitPhone.auth(ankit);
            ankitPhone.subscribe(g, ChatTestSupport.rev(ankit, g));
            yash.req()
                    .delete("/api/v1/groups/" + g + "/members/" + ankitMember)
                    .then()
                    .statusCode(204);
            ankitPhone.await(e -> type(e, "group.removed"));
            sendOk(yash, g, "after removal");
            ankitPhone.send(Map.of("type", "ping"));
            JsonNode next = ankitPhone.await(e -> !type(e, "members.changed"));
            assertThat(next.path("type").asText()).isEqualTo("pong");
        }
    }

    private URI uri() {
        return URI.create(wsHttp.toString().replaceFirst("^http", "ws"));
    }

    private static boolean type(JsonNode e, String type) {
        return type.equals(e.path("type").asText());
    }

    private static String msgId(JsonNode e) {
        return e.at("/message/id").asText();
    }

    /** A minimal test client: collects frames in a queue. */
    static final class Client implements WebSocket.Listener, AutoCloseable {

        final LinkedBlockingQueue<JsonNode> frames = new LinkedBlockingQueue<>();
        final CompletableFuture<Integer> closed = new CompletableFuture<>();
        private final StringBuilder partial = new StringBuilder();
        private WebSocket ws;

        static Client open(URI uri) throws Exception {
            Client c = new Client();
            c.ws = HttpClient.newHttpClient()
                    .newWebSocketBuilder()
                    .buildAsync(uri, c)
                    .get(WAIT.toSeconds(), TimeUnit.SECONDS);
            return c;
        }

        void auth(TestUsers.Session s) throws Exception {
            send(Map.of("type", "auth", "token", s.accessToken()));
            await(e -> type(e, "ready"));
        }

        void subscribe(String groupId, long afterRev) throws Exception {
            send(Map.of("type", "subscribe", "groupId", groupId, "afterRev", afterRev));
            await(e -> type(e, "sync"));
        }

        void send(Map<String, Object> frame) throws Exception {
            ws.sendText(JSON.writeValueAsString(frame), true).get(WAIT.toSeconds(), TimeUnit.SECONDS);
        }

        /** Waits for the first frame matching {@code p}, skipping others. */
        JsonNode await(Predicate<JsonNode> p) throws Exception {
            long deadline = System.nanoTime() + WAIT.toNanos();
            while (System.nanoTime() < deadline) {
                JsonNode f = frames.poll(100, TimeUnit.MILLISECONDS);
                if (f != null && p.test(f)) {
                    return f;
                }
            }
            throw new AssertionError("No matching frame; still queued: " + frames);
        }

        @Override
        public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
            partial.append(data);
            if (last) {
                try {
                    frames.add(JSON.readTree(partial.toString()));
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                partial.setLength(0);
            }
            webSocket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
            closed.complete(statusCode);
            return null;
        }

        @Override
        public void onError(WebSocket webSocket, Throwable error) {
            closed.completeExceptionally(error);
        }

        @Override
        public void close() {
            if (!ws.isOutputClosed()) {
                ws.sendClose(WebSocket.NORMAL_CLOSURE, "bye");
            }
        }
    }
}
