package app.tripledger.app.group;

import static app.tripledger.app.group.GroupTestSupport.GROUPS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

@QuarkusTest
class GroupApiTest {

    @Test
    void creatorBecomesAdminAndCustodian() {
        var yash = TestUsers.register("Yash");
        String id = yash.req()
                .body(Map.of(
                        "name", "  Udaipur   Trip ",
                        "startDate", "2026-12-20",
                        "endDate", "2026-12-24",
                        "fundEnabled", true,
                        "targetPerMember", "5000"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .body("name", equalTo("Udaipur Trip"))
                .body("currency", equalTo("INR"))
                .body("status", equalTo("ACTIVE"))
                .body("memberCount", equalTo(1))
                .body("fund.enabled", equalTo(true))
                .body("fund.targetPerMember", equalTo("5000.00"))
                .body("me.role", equalTo("ADMIN"))
                .body("me.isCustodian", equalTo(true))
                .extract()
                .path("id");

        yash.req()
                .get(GROUPS + "/" + id + "/members")
                .then()
                .statusCode(200)
                .body("size()", equalTo(1))
                .body("[0].displayName", equalTo("Yash"))
                .body("[0].isCustodian", equalTo(true))
                .body("[0].isPlaceholder", equalTo(false));

        yash.req().get(GROUPS).then().statusCode(200).body("id", hasItem(id));
    }

    @Test
    void createValidation() {
        var u = TestUsers.register("Validator");
        u.req().body(Map.of("name", " ")).post(GROUPS).then().statusCode(400);
        u.req().body(Map.of("name", "T", "currency", "XYZ")).post(GROUPS).then().statusCode(400);
        u.req()
                .body(Map.of("name", "T", "targetPerMember", "12.345"))
                .post(GROUPS)
                .then()
                .statusCode(400);
        u.req()
                .body(Map.of("name", "T", "targetPerMember", "-5"))
                .post(GROUPS)
                .then()
                .statusCode(400);
        u.req()
                .body(Map.of("name", "T", "startDate", "2026-12-24", "endDate", "2026-12-20"))
                .post(GROUPS)
                .then()
                .statusCode(400)
                .body("violations.field", hasItem("endDate"));
    }

    @Test
    void idempotentCreateReturnsTheSameGroup() {
        var u = TestUsers.register("Retry");
        String key = "create-" + UUID.randomUUID();
        String first = u.req()
                .header("Idempotency-Key", key)
                .body(Map.of("name", "Goa"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        String second = u.req()
                .header("Idempotency-Key", key)
                .body(Map.of("name", "Goa"))
                .post(GROUPS)
                .then()
                .statusCode(200)
                .extract()
                .path("id");
        assertThat(second).isEqualTo(first);
        u.req().get(GROUPS).then().body("size()", equalTo(1));
    }

    @Test
    void updateUsesOptimisticVersion() {
        var admin = TestUsers.register("Admin");
        String id = GroupTestSupport.createGroup(admin, "Manali");
        int version = admin.req().get(GROUPS + "/" + id).then().extract().path("version");

        admin.req()
                .body(Map.of("name", "Manali 2026", "version", version, "aiEnabled", false))
                .patch(GROUPS + "/" + id)
                .then()
                .statusCode(200)
                .body("name", equalTo("Manali 2026"))
                .body("settings.aiEnabled", equalTo(false))
                .body("version", equalTo(version + 1));

        // A second edit based on the old version is rejected instead of silently overwriting.
        admin.req()
                .body(Map.of("name", "Stale edit", "version", version))
                .patch(GROUPS + "/" + id)
                .then()
                .statusCode(412);
        admin.req().get(GROUPS + "/" + id).then().body("name", equalTo("Manali 2026"));
    }

    @Test
    void onlyAdminsChangeTheGroup() {
        var admin = TestUsers.register("Owner");
        var member = TestUsers.register("Guest");
        String id = GroupTestSupport.createGroup(admin, "Rishikesh");
        GroupTestSupport.join(admin, id, member);

        member.req().get(GROUPS + "/" + id).then().statusCode(200).body("me.role", equalTo("MEMBER"));
        member.req()
                .body(Map.of("name", "Hijack"))
                .patch(GROUPS + "/" + id)
                .then()
                .statusCode(403);
        member.req()
                .body(Map.of("status", "ARCHIVED"))
                .post(GROUPS + "/" + id + "/status")
                .then()
                .statusCode(403);
        member.req().delete(GROUPS + "/" + id).then().statusCode(403);
        member.req()
                .body(Map.of())
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(403);
        member.req()
                .body(Map.of("members", java.util.List.of(Map.of("displayName", "X"))))
                .post(GROUPS + "/" + id + "/members")
                .then()
                .statusCode(403);
    }

    @Test
    void archiveUnarchiveAndSoftDelete() {
        var admin = TestUsers.register("Archiver");
        String id = GroupTestSupport.createGroup(admin, "Old trip");
        admin.req()
                .body(Map.of("status", "ARCHIVED"))
                .post(GROUPS + "/" + id + "/status")
                .then()
                .statusCode(200)
                .body("status", equalTo("ARCHIVED"));
        // Archived groups take no new members.
        admin.req()
                .body(Map.of())
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(409);
        admin.req()
                .body(Map.of("status", "SETTLED"))
                .post(GROUPS + "/" + id + "/status")
                .then()
                .statusCode(409);
        admin.req()
                .body(Map.of("status", "ACTIVE"))
                .post(GROUPS + "/" + id + "/status")
                .then()
                .statusCode(200);

        admin.req().delete(GROUPS + "/" + id).then().statusCode(204);
        admin.req().get(GROUPS + "/" + id).then().statusCode(404);
        admin.req().get(GROUPS).then().body("id", not(hasItem(id)));
    }

    @Test
    void clearingOptionalFieldsAndUnknownGroup() {
        var u = TestUsers.register("Cleaner");
        Map<String, Object> body = new HashMap<>();
        body.put("name", "Desc");
        body.put("description", "will be cleared");
        String id =
                u.req().body(body).post(GROUPS).then().statusCode(201).extract().path("id");
        u.req()
                .body(Map.of("description", ""))
                .patch(GROUPS + "/" + id)
                .then()
                .statusCode(200)
                .body("description", nullValue());

        u.req().get(GROUPS + "/000000000000000000000000").then().statusCode(404);
        u.req().get(GROUPS + "/not-an-id").then().statusCode(404);
    }
}
