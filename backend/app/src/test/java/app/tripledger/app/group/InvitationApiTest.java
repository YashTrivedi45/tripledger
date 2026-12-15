package app.tripledger.app.group;

import static app.tripledger.app.group.GroupTestSupport.GROUPS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

@QuarkusTest
class InvitationApiTest {

    private static final String JOIN = "/api/v1/invitations/";

    /**
     * Scenario A: Yash creates the trip, adds the other 13 people up front, and they claim their places as they
     * install the app. Their member ids never change, so anything recorded against them stays theirs.
     */
    @Test
    void scenarioA_fourteenPeopleTrip() {
        var yash = TestUsers.register("Yash");
        String id = yash.req()
                .body(Map.of("name", "Udaipur trip", "fundEnabled", true, "targetPerMember", "5000"))
                .post(GROUPS)
                .then()
                .statusCode(201)
                .extract()
                .path("id");
        var placeholders = GroupTestSupport.addPlaceholders(
                yash,
                id,
                "Ankit",
                "Kedar",
                "Mayur",
                "Bhargav",
                "Kishan",
                "Dhruv",
                "Dhaval",
                "Smit",
                "Urvil",
                "Parth",
                "Harsh",
                "Ravi bhai",
                "Pruthvi");
        assertThat(placeholders).hasSize(13);
        assertThat(placeholders).allMatch(m -> Boolean.TRUE.equals(m.get("isPlaceholder")));
        yash.req()
                .get(GROUPS + "/" + id + "/members")
                .then()
                .body("size()", equalTo(14))
                .body(
                        "joinOrder",
                        equalTo(java.util.stream.IntStream.rangeClosed(1, 14)
                                .boxed()
                                .toList()));
        yash.req().get(GROUPS + "/" + id).then().body("memberCount", equalTo(14));

        String code = yash.req()
                .body(Map.of())
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(201)
                .body("code", matchesPattern("^[0-9A-HJKMNP-TV-Z]{10}$"))
                .body("link", matchesPattern("^tripledger://join/.{10}$"))
                .body("maxUses", equalTo(50))
                .extract()
                .path("code");

        // Kedar previews (typing the code loosely) and claims his placeholder.
        var kedar = TestUsers.register("Kedar Shah");
        String loose = code.substring(0, 5).toLowerCase() + "-" + code.substring(5);
        String kedarId = GroupTestSupport.memberIdByName(yash, id, "Kedar");
        kedar.req()
                .get(JOIN + loose)
                .then()
                .statusCode(200)
                .body("groupName", equalTo("Udaipur trip"))
                .body("memberCount", equalTo(14))
                .body("invitedBy", equalTo("Yash"))
                .body("alreadyMember", equalTo(false))
                .body("groupId", nullValue())
                .body("claimablePlaceholders.displayName", hasItem("Kedar"));
        kedar.req()
                .body(Map.of("claimMemberId", kedarId))
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(200)
                .body("id", equalTo(id))
                .body("me.memberId", equalTo(kedarId))
                .body("me.role", equalTo("MEMBER"));
        yash.req()
                .get(GROUPS + "/" + id + "/members")
                .then()
                .body("size()", equalTo(14))
                .body("find { it.id == '" + kedarId + "' }.isPlaceholder", equalTo(false))
                .body("find { it.id == '" + kedarId + "' }.displayName", equalTo("Kedar"));
        yash.req().get(GROUPS + "/" + id).then().body("memberCount", equalTo(14));

        // Accepting again is harmless; the same placeholder cannot be claimed twice.
        kedar.req().body(Map.of()).post(JOIN + code + "/accept").then().statusCode(200);
        var impostor = TestUsers.register("Impostor");
        impostor.req()
                .body(Map.of("claimMemberId", kedarId))
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(409);

        // Someone not in the original list joins as a new member under their profile name.
        var guest = TestUsers.register("Neel");
        guest.req()
                .body(Map.of())
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(200)
                .body("me.role", equalTo("MEMBER"));
        yash.req().get(GROUPS + "/" + id).then().body("memberCount", equalTo(15));

        yash.req()
                .get(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(200)
                .body("[0].uses", equalTo(2))
                .body("[0].status", equalTo("ACTIVE"));
    }

    @Test
    void personalInviteIsForOnePlaceholderOnce() {
        var yash = TestUsers.register("Yash");
        String id = GroupTestSupport.createGroup(yash, "Personal");
        String parthId = (String) GroupTestSupport.addPlaceholders(yash, id, "Parth", "Harsh")
                .get(0)
                .get("id");
        String harshId = GroupTestSupport.memberIdByName(yash, id, "Harsh");

        String code = yash.req()
                .body(Map.of("placeholderMemberId", parthId, "maxUses", 10))
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(201)
                .body("maxUses", equalTo(1))
                .body("placeholderMemberId", equalTo(parthId))
                .extract()
                .path("code");

        var parth = TestUsers.register("Parth");
        parth.req()
                .get(JOIN + code)
                .then()
                .body("reservedForPlaceholder", equalTo(true))
                .body("claimablePlaceholders.memberId", equalTo(List.of(parthId)));
        parth.req()
                .body(Map.of("claimMemberId", harshId))
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(409);
        parth.req()
                .body(Map.of())
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(200)
                .body("me.memberId", equalTo(parthId));

        var other = TestUsers.register("Other");
        other.req().get(JOIN + code).then().statusCode(404);
        other.req().body(Map.of()).post(JOIN + code + "/accept").then().statusCode(404);
    }

    @Test
    void revokedOrInvalidCodesDoNotWork() {
        var yash = TestUsers.register("Yash");
        String id = GroupTestSupport.createGroup(yash, "Revoked");
        var created = yash.req()
                .body(Map.of())
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(201)
                .extract();
        String code = created.path("code");
        String invitationId = created.path("id");

        yash.req()
                .delete(GROUPS + "/" + id + "/invitations/" + invitationId)
                .then()
                .statusCode(204);
        yash.req().get(GROUPS + "/" + id + "/invitations").then().body("[0].status", equalTo("REVOKED"));

        var u = TestUsers.register("Late");
        u.req().get(JOIN + code).then().statusCode(404);
        u.req().body(Map.of()).post(JOIN + code + "/accept").then().statusCode(404);
        u.req().get(JOIN + "nonsense").then().statusCode(404);

        yash.req()
                .body(Map.of("maxUses", 0))
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(400);
        yash.req()
                .body(Map.of("expiresInDays", 365))
                .post(GROUPS + "/" + id + "/invitations")
                .then()
                .statusCode(400);
    }

    @Test
    void joinerWhoseNameIsTakenPicksAnother() {
        var yash = TestUsers.register("Yash");
        String id = GroupTestSupport.createGroup(yash, "Clash");
        String code = GroupTestSupport.invite(yash, id);
        var otherYash = TestUsers.register("Yash");
        otherYash
                .req()
                .body(Map.of())
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(409)
                .body("reason", equalTo("display-name-taken"));
        otherYash
                .req()
                .body(Map.of("displayName", "Yash P"))
                .post(JOIN + code + "/accept")
                .then()
                .statusCode(200);
        yash.req().get(GROUPS + "/" + id).then().body("memberCount", equalTo(2));
        // The failed attempt did not use up the invite.
        yash.req().get(GROUPS + "/" + id + "/invitations").then().body("[0].uses", equalTo(1));
    }
}
