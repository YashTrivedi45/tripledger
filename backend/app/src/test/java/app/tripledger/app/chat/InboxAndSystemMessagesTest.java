package app.tripledger.app.chat;

import static app.tripledger.app.chat.ChatTestSupport.messages;
import static app.tripledger.app.chat.ChatTestSupport.sendOk;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.hamcrest.Matchers.equalTo;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class InboxAndSystemMessagesTest {

    @Test
    void joiningPostsOneSystemMessage() {
        var yash = TestUsers.register("Yash");
        String g = ChatTestSupport.createGroup(yash, "Goa");
        var ankit = TestUsers.register("Ankit Patel");
        ChatTestSupport.join(yash, g, ankit);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> {
            List<Map<String, Object>> system =
                    yash.req().get(messages(g)).then().extract().path("messages.findAll { it.kind == 'SYSTEM_EVENT' }");
            assertThat(system).hasSize(1);
            assertThat(system.get(0).get("text")).isEqualTo("Ankit Patel joined the group");
            assertThat(system.get(0).get("senderMemberId")).isNull();
        });
    }

    @Test
    void inboxShowsLastMessageAndUnreadCounts() {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        String goa = ChatTestSupport.createGroup(yash, "Goa");
        String quiet = ChatTestSupport.createGroup(yash, "Quiet");
        ChatTestSupport.join(yash, goa, ankit);
        // Let the join announcement land so the counts below are stable.
        await().atMost(Duration.ofSeconds(10))
                .until(() -> yash.req()
                                .get(messages(goa))
                                .then()
                                .extract()
                                .<List<?>>path("messages")
                                .size()
                        == 1);

        sendOk(ankit, goa, "first");
        Map<String, Object> last = sendOk(ankit, goa, "Hotel booked 🎉");
        sendOk(yash, goa, "great"); // my own messages never count as unread

        yash.req()
                .get("/api/v1/chats")
                .then()
                .statusCode(200)
                .body("size()", equalTo(2))
                .body("[0].groupId", equalTo(goa))
                .body("[0].unreadCount", equalTo(3)) // join announcement + Ankit's two
                .body("[0].lastMessage.text", equalTo("great"))
                .body("[1].groupId", equalTo(quiet))
                .body("[1].unreadCount", equalTo(0));

        yash.req()
                .body(Map.of("seq", last.get("seq")))
                .post(messages(goa) + "/read")
                .then()
                .statusCode(200)
                .body("lastReadSeq", equalTo(last.get("seq")));
        // Read position never moves backwards.
        yash.req()
                .body(Map.of("seq", 1))
                .post(messages(goa) + "/read")
                .then()
                .body("lastReadSeq", equalTo(last.get("seq")));
        yash.req().get("/api/v1/chats").then().body("[0].unreadCount", equalTo(0));
        ankit.req().get("/api/v1/chats").then().body("size()", equalTo(1)).body("[0].unreadCount", equalTo(2));
    }

    @Test
    void outsidersCannotReadOrWriteAnotherGroupsChat() {
        var yash = TestUsers.register("Yash");
        var stranger = TestUsers.register("Stranger");
        String g = ChatTestSupport.createGroup(yash, "Private");
        String id = (String) sendOk(yash, g, "secret").get("id");

        stranger.req().get(messages(g)).then().statusCode(404);
        ChatTestSupport.send(stranger, g, ChatTestSupport.clientId(), "hi").statusCode(404);
        stranger.req().delete(messages(g) + "/" + id).then().statusCode(404);
        stranger.req().get(messages(g) + "/" + id + "/history").then().statusCode(404);
        // A message id from one group cannot be reached through another group the user belongs to.
        String own = ChatTestSupport.createGroup(stranger, "Mine");
        stranger.req().delete(messages(own) + "/" + id).then().statusCode(404);
        stranger.req().get("/api/v1/chats").then().body("groupId", equalTo(List.of(own)));
    }
}
