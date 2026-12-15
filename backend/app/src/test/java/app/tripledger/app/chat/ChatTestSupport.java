package app.tripledger.app.chat;

import app.tripledger.app.support.TestUsers;
import io.restassured.response.ValidatableResponse;
import java.util.Map;
import java.util.UUID;

/** Small helpers for chat API tests. */
final class ChatTestSupport {

    static final String GROUPS = "/api/v1/groups";

    private ChatTestSupport() {}

    static String messages(String groupId) {
        return GROUPS + "/" + groupId + "/messages";
    }

    static String clientId() {
        return "c-" + UUID.randomUUID().toString().replace("-", "").substring(0, 20);
    }

    static ValidatableResponse send(TestUsers.Session s, String groupId, String clientMessageId, String text) {
        return s.req()
                .body(Map.of("clientMessageId", clientMessageId, "text", text))
                .post(messages(groupId))
                .then();
    }

    static Map<String, Object> sendOk(TestUsers.Session s, String groupId, String text) {
        return send(s, groupId, clientId(), text).statusCode(201).extract().path("$");
    }

    static String createGroup(TestUsers.Session s, String name) {
        return s.req()
                .body(Map.of("name", name, "currency", "INR"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
    }

    /** Joins via a fresh invite and returns the new member's id. */
    static String join(TestUsers.Session admin, String groupId, TestUsers.Session joiner) {
        String code = admin.req()
                .body(Map.of())
                .post(GROUPS + "/" + groupId + "/invitations")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
        return joiner.req()
                .body(Map.of())
                .post("/api/v1/invitations/" + code + "/accept")
                .then()
                .statusCode(200)
                .extract()
                .path("me.memberId");
    }

    static long rev(TestUsers.Session s, String groupId) {
        Number rev =
                s.req().get(messages(groupId)).then().statusCode(200).extract().path("rev");
        return rev.longValue();
    }
}
