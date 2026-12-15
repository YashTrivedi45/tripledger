package app.tripledger.app.chat;

import static app.tripledger.app.chat.ChatTestSupport.clientId;
import static app.tripledger.app.chat.ChatTestSupport.messages;
import static app.tripledger.app.chat.ChatTestSupport.send;
import static app.tripledger.app.chat.ChatTestSupport.sendOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.nullValue;

import app.tripledger.app.support.TestUsers;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.bson.Document;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

@QuarkusTest
class MessageApiTest {

    @Inject
    MongoClient mongo;

    @ConfigProperty(name = "quarkus.mongodb.database")
    String database;

    @Test
    void sendIsIdempotentPerClientMessageId() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        String cid = clientId();

        Map<String, Object> first = send(yash, g, cid, "  Hello   team  ")
                .statusCode(201)
                .body("text", equalTo("Hello   team"))
                .body("kind", equalTo("USER_TEXT"))
                .body("seq", equalTo(1))
                .body("clientMessageId", equalTo(cid))
                .extract()
                .path("$");
        // The phone retries after a timeout: same message back, nothing new stored.
        send(yash, g, cid, "Hello team").statusCode(200).body("id", equalTo(first.get("id")));
        yash.req().get(messages(g)).then().body("messages.size()", equalTo(1));

        // A different user cannot claim someone else's client id.
        var ankit = TestUsers.register("Ankit");
        ChatTestSupport.join(yash, g, ankit);
        send(ankit, g, cid, "hijack").statusCode(409);
    }

    @Test
    void rejectsBlankOversizedAndMalformedMessages() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        send(yash, g, clientId(), "   ").statusCode(400);
        send(yash, g, clientId(), "x".repeat(4001)).statusCode(400);
        send(yash, g, "bad id!", "hi").statusCode(400);
    }

    @Test
    void concurrentSendsGetContiguousSequenceNumbers() throws Exception {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Rush");
        var others = new ArrayList<TestUsers.Session>();
        for (int i = 0; i < 4; i++) {
            var u = TestUsers.register("Friend " + i);
            ChatTestSupport.join(yash, g, u);
            others.add(u);
        }
        long revBefore = ChatTestSupport.rev(yash, g);
        int perUser = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(others.size() * perUser);
        try {
            List<Future<Integer>> results = new ArrayList<>();
            for (var u : others) {
                for (int i = 0; i < perUser; i++) {
                    int n = i;
                    results.add(pool.submit(() -> {
                        start.await();
                        return send(u, g, clientId(), "msg " + n).extract().statusCode();
                    }));
                }
            }
            start.countDown();
            for (var r : results) {
                assertThat(r.get()).isEqualTo(201);
            }
        } finally {
            pool.shutdownNow();
        }
        List<Integer> seqs = yash.req()
                .queryParam("limit", 100)
                .get(messages(g))
                .then()
                .extract()
                .path("messages.seq");
        // Join announcements are created by the outbox and may still be arriving: check user messages only.
        List<Integer> userSeqs = yash.req()
                .queryParam("afterRev", revBefore)
                .queryParam("limit", 200)
                .get(messages(g))
                .then()
                .extract()
                .path("messages.findAll { it.kind == 'USER_TEXT' }.seq");
        assertThat(userSeqs).hasSize(others.size() * perUser).doesNotHaveDuplicates();
        // Every seq from 1 to the newest exists exactly once: no gaps, no duplicates.
        List<Integer> all = new ArrayList<>(seqs);
        assertThat(all).doesNotHaveDuplicates();
        int max = all.stream().mapToInt(Integer::intValue).max().orElse(0);
        assertThat(all)
                .hasSize(max)
                .containsAll(
                        java.util.stream.IntStream.rangeClosed(1, max).boxed().toList());
    }

    @Test
    void editKeepsHistoryAndOnlyTheAuthorMayEdit() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        var ankit = TestUsers.register("Ankit");
        ChatTestSupport.join(yash, g, ankit);
        String id = (String) sendOk(ankit, g, "Dinner 1200").get("id");
        long revBefore = ChatTestSupport.rev(ankit, g);

        ankit.req()
                .body(Map.of("text", "Dinner 1500"))
                .patch(messages(g) + "/" + id)
                .then()
                .statusCode(200)
                .body("text", equalTo("Dinner 1500"))
                .body("edited", equalTo(true));
        // The admin may delete but not edit other people's words.
        yash.req()
                .body(Map.of("text", "Dinner 0"))
                .patch(messages(g) + "/" + id)
                .then()
                .statusCode(403);

        ankit.req()
                .get(messages(g) + "/" + id + "/history")
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].text", equalTo("Dinner 1200"));

        // Catch-up from before the edit returns the edited message once.
        ankit.req()
                .queryParam("afterRev", revBefore)
                .get(messages(g))
                .then()
                .body("messages.size()", equalTo(1))
                .body("messages[0].text", equalTo("Dinner 1500"))
                .body("rev", equalTo((int) revBefore + 1));

        Document audit = auditFor(id, "MESSAGE_EDITED");
        assertThat(audit).isNotNull();
    }

    @Test
    void deleteLeavesATombstoneAndKeepsTheTextInTheAuditLog() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        var ankit = TestUsers.register("Ankit");
        var kedar = TestUsers.register("Kedar");
        ChatTestSupport.join(yash, g, ankit);
        ChatTestSupport.join(yash, g, kedar);
        String mine = (String) sendOk(ankit, g, "oops").get("id");
        String other = (String) sendOk(ankit, g, "rude words").get("id");

        // Another member cannot delete it; the author and the admin can.
        kedar.req().delete(messages(g) + "/" + mine).then().statusCode(403);
        ankit.req()
                .delete(messages(g) + "/" + mine)
                .then()
                .statusCode(200)
                .body("deleted", equalTo(true))
                .body("text", nullValue());
        yash.req().delete(messages(g) + "/" + other).then().statusCode(200);
        // Deleted messages cannot be edited, and deleting again is harmless.
        ankit.req()
                .body(Map.of("text", "x"))
                .patch(messages(g) + "/" + mine)
                .then()
                .statusCode(409);
        ankit.req().delete(messages(g) + "/" + mine).then().statusCode(200);

        kedar.req()
                .get(messages(g))
                .then()
                .body("messages.findAll { it.id == '" + mine + "' }[0].deleted", equalTo(true))
                .body("messages.findAll { it.id == '" + mine + "' }[0].text", nullValue());

        Document audit = auditFor(other, "MESSAGE_DELETED");
        assertThat(audit).isNotNull();
        Document details = audit.get("details", Document.class);
        assertThat(details.getString("text")).isEqualTo("rude words");
        assertThat(details.getBoolean("byAuthor")).isFalse();
    }

    @Test
    void archivedGroupsAreReadOnly() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Old trip");
        String id = (String) sendOk(yash, g, "memories").get("id");
        yash.req()
                .body(Map.of("status", "ARCHIVED"))
                .post("/api/v1/groups/" + g + "/status")
                .then()
                .statusCode(200);
        send(yash, g, clientId(), "more").statusCode(409);
        yash.req()
                .body(Map.of("text", "x"))
                .patch(messages(g) + "/" + id)
                .then()
                .statusCode(409);
        yash.req().get(messages(g)).then().statusCode(200).body("messages.size()", equalTo(1));
    }

    @Test
    void historyPagesBackwardsBySeq() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        for (int i = 1; i <= 5; i++) {
            sendOk(yash, g, "m" + i);
        }
        yash.req()
                .queryParam("limit", 2)
                .get(messages(g))
                .then()
                .body("messages.text", equalTo(List.of("m4", "m5")))
                .body("hasMore", equalTo(true));
        yash.req()
                .queryParam("limit", 10)
                .queryParam("beforeSeq", 4)
                .get(messages(g))
                .then()
                .body("messages.text", equalTo(List.of("m1", "m2", "m3")))
                .body("hasMore", equalTo(false));
    }

    private Document auditFor(String messageId, String action) {
        return mongo.getDatabase(database)
                .getCollection("audit_logs")
                .find(Filters.and(Filters.eq("entityId", new ObjectId(messageId)), Filters.eq("action", action)))
                .first();
    }
}
