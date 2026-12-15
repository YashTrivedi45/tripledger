package app.tripledger.app.group;

import app.tripledger.app.support.TestUsers;
import java.util.List;
import java.util.Map;

/** Small helpers for group API tests. */
final class GroupTestSupport {

    static final String GROUPS = "/api/v1/groups";

    private GroupTestSupport() {}

    static String createGroup(TestUsers.Session s, String name) {
        return s.req()
                .body(Map.of("name", name, "currency", "INR"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
    }

    static List<Map<String, Object>> addPlaceholders(TestUsers.Session admin, String groupId, String... names) {
        return admin.req()
                .body(Map.of(
                        "members",
                        java.util.Arrays.stream(names)
                                .map(n -> Map.of("displayName", n))
                                .toList()))
                .post(GROUPS + "/" + groupId + "/members")
                .then()
                .statusCode(201)
                .extract()
                .path("$");
    }

    static String invite(TestUsers.Session admin, String groupId) {
        return admin.req()
                .body(Map.of())
                .post(GROUPS + "/" + groupId + "/invitations")
                .then()
                .statusCode(201)
                .extract()
                .path("code");
    }

    /** Joins via a fresh invite and returns the new member's id. */
    static String join(TestUsers.Session admin, String groupId, TestUsers.Session joiner) {
        String code = invite(admin, groupId);
        return joiner.req()
                .body(Map.of())
                .post("/api/v1/invitations/" + code + "/accept")
                .then()
                .statusCode(200)
                .extract()
                .path("me.memberId");
    }

    static String memberIdByName(TestUsers.Session s, String groupId, String name) {
        List<Map<String, Object>> members = s.req()
                .get(GROUPS + "/" + groupId + "/members")
                .then()
                .statusCode(200)
                .extract()
                .path("$");
        return members.stream()
                .filter(m -> name.equals(m.get("displayName")))
                .map(m -> (String) m.get("id"))
                .findFirst()
                .orElseThrow();
    }
}
