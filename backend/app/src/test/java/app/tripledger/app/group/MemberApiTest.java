package app.tripledger.app.group;

import static app.tripledger.app.group.GroupTestSupport.GROUPS;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class MemberApiTest {

    @Test
    void namesAndAliasesAreUniqueIgnoringCaseAndAccents() {
        var admin = TestUsers.register("Yash");
        String id = GroupTestSupport.createGroup(admin, "Names");
        admin.req()
                .body(Map.of("members", List.of(Map.of("displayName", "Ravi bhai", "aliases", List.of("Ravi", "RB")))))
                .post(GROUPS + "/" + id + "/members")
                .then()
                .statusCode(201)
                .body("[0].aliases", equalTo(List.of("Ravi", "RB")));

        for (String clash : List.of("ravi BHAI", "rb", "Yash", "Rávi")) {
            admin.req()
                    .body(Map.of("members", List.of(Map.of("displayName", clash))))
                    .post(GROUPS + "/" + id + "/members")
                    .then()
                    .statusCode(409);
        }
        admin.req()
                .body(Map.of("members", List.of(Map.of("displayName", "Kishan", "aliases", List.of("ravi")))))
                .post(GROUPS + "/" + id + "/members")
                .then()
                .statusCode(409)
                .body("reason", equalTo("alias-taken"));
    }

    @Test
    void aFailedBatchAddsNobody() {
        var admin = TestUsers.register("Batcher");
        String id = GroupTestSupport.createGroup(admin, "Atomic");
        admin.req()
                .body(Map.of("members", List.of(Map.of("displayName", "Kedar"), Map.of("displayName", "KEDAR"))))
                .post(GROUPS + "/" + id + "/members")
                .then()
                .statusCode(409);
        // The transaction rolled back: the first insert and the member count are undone.
        admin.req()
                .get(GROUPS + "/" + id + "/members")
                .then()
                .body("size()", equalTo(1))
                .body("displayName", not(hasItem("Kedar")));
        admin.req().get(GROUPS + "/" + id).then().body("memberCount", equalTo(1));
    }

    @Test
    void rolesFollowTheMembershipRules() {
        var yash = TestUsers.register("Yash");
        var ankit = TestUsers.register("Ankit");
        String id = GroupTestSupport.createGroup(yash, "Roles");
        String yashId = GroupTestSupport.memberIdByName(yash, id, "Yash");
        String ankitId = GroupTestSupport.join(yash, id, ankit);
        String kedarId = (String)
                GroupTestSupport.addPlaceholders(yash, id, "Kedar").get(0).get("id");
        String members = GROUPS + "/" + id + "/members/";

        // A member cannot promote themself; placeholders cannot be admins.
        ankit.req()
                .body(Map.of("role", "ADMIN"))
                .patch(members + ankitId)
                .then()
                .statusCode(403);
        yash.req().body(Map.of("role", "ADMIN")).patch(members + kedarId).then().statusCode(409);
        // The last admin, who is also the custodian, cannot step down or leave.
        yash.req().body(Map.of("role", "MEMBER")).patch(members + yashId).then().statusCode(409);
        yash.req().delete(members + yashId).then().statusCode(409);

        yash.req()
                .body(Map.of("role", "ADMIN"))
                .patch(members + ankitId)
                .then()
                .statusCode(200)
                .body("role", equalTo("ADMIN"));
        // Two admins now, but Yash still holds the fund.
        yash.req().body(Map.of("role", "MEMBER")).patch(members + yashId).then().statusCode(409);
        ankit.req()
                .body(Map.of("role", "MEMBER"))
                .patch(members + ankitId)
                .then()
                .statusCode(200);
    }

    @Test
    void membersEditOnlyThemselves() {
        var yash = TestUsers.register("Yash");
        var dhruv = TestUsers.register("Dhruv");
        String id = GroupTestSupport.createGroup(yash, "Self edit");
        String dhruvId = GroupTestSupport.join(yash, id, dhruv);
        String yashId = GroupTestSupport.memberIdByName(yash, id, "Yash");
        String members = GROUPS + "/" + id + "/members/";

        dhruv.req()
                .body(Map.of("displayName", "Dhruv P", "aliases", List.of("DP")))
                .patch(members + dhruvId)
                .then()
                .statusCode(200)
                .body("displayName", equalTo("Dhruv P"));
        dhruv.req()
                .body(Map.of("displayName", "Boss"))
                .patch(members + yashId)
                .then()
                .statusCode(403);
        dhruv.req().delete(members + yashId).then().statusCode(403);
    }

    @Test
    void leavingAndRemovingKeepsTheRecord() {
        var yash = TestUsers.register("Yash");
        var smit = TestUsers.register("Smit");
        String id = GroupTestSupport.createGroup(yash, "Leave");
        String smitId = GroupTestSupport.join(yash, id, smit);
        String urvilId = (String)
                GroupTestSupport.addPlaceholders(yash, id, "Urvil").get(0).get("id");

        smit.req().delete(GROUPS + "/" + id + "/members/" + smitId).then().statusCode(204);
        smit.req().get(GROUPS + "/" + id).then().statusCode(404);
        yash.req().delete(GROUPS + "/" + id + "/members/" + urvilId).then().statusCode(204);

        yash.req().get(GROUPS + "/" + id).then().body("memberCount", equalTo(1));
        yash.req()
                .get(GROUPS + "/" + id + "/members?includeRemoved=true")
                .then()
                .body("size()", equalTo(3))
                .body("findAll { it.status == 'REMOVED' }.displayName", equalTo(List.of("Smit", "Urvil")));
        // A removed member's name can be used again.
        GroupTestSupport.addPlaceholders(yash, id, "Urvil");

        // Smit rejoins with the same member id, so their history stays attached.
        String rejoined = GroupTestSupport.join(yash, id, smit);
        org.assertj.core.api.Assertions.assertThat(rejoined).isEqualTo(smitId);
    }
}
