package app.tripledger.app.group;

import static app.tripledger.app.group.GroupTestSupport.GROUPS;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import io.restassured.response.Response;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Test;

/**
 * Scenario G: members of one group can see nothing of another. Every group endpoint answers 404 to an outsider,
 * exactly as for a group that does not exist, so group ids cannot even be confirmed.
 */
@QuarkusTest
class GroupIsolationTest {

    @Test
    void scenarioG_outsidersGet404Everywhere() {
        var goaAdmin = TestUsers.register("Goa admin");
        var udaipurAdmin = TestUsers.register("Udaipur admin");
        String goa = GroupTestSupport.createGroup(goaAdmin, "Goa");
        GroupTestSupport.createGroup(udaipurAdmin, "Udaipur");
        String goaMember = (String)
                GroupTestSupport.addPlaceholders(goaAdmin, goa, "Mayur").get(0).get("id");
        String goaInvite = goaAdmin.req()
                .body(Map.of())
                .post(GROUPS + "/" + goa + "/invitations")
                .then()
                .extract()
                .path("id");

        String base = GROUPS + "/" + goa;
        List<Function<TestUsers.Session, Response>> calls = List.of(
                s -> s.req().get(base),
                s -> s.req().body(Map.of("name", "x")).patch(base),
                s -> s.req().delete(base),
                s -> s.req().body(Map.of("status", "ARCHIVED")).post(base + "/status"),
                s -> s.req().get(base + "/members"),
                s -> s.req()
                        .body(Map.of("members", List.of(Map.of("displayName", "Spy"))))
                        .post(base + "/members"),
                s -> s.req().body(Map.of("displayName", "x")).patch(base + "/members/" + goaMember),
                s -> s.req().delete(base + "/members/" + goaMember),
                s -> s.req().body(Map.of()).post(base + "/invitations"),
                s -> s.req().get(base + "/invitations"),
                s -> s.req().delete(base + "/invitations/" + goaInvite));
        for (var call : calls) {
            call.apply(udaipurAdmin).then().statusCode(404);
        }
        udaipurAdmin.req().get(GROUPS).then().body("name", not(hasItem("Goa")));

        // Nothing changed in Goa.
        goaAdmin.req()
                .get(base)
                .then()
                .statusCode(200)
                .body("name", equalTo("Goa"))
                .body("memberCount", equalTo(2));
    }

    @Test
    void unauthenticatedRequestsAre401() {
        io.restassured.RestAssured.given().get(GROUPS).then().statusCode(401);
        io.restassured.RestAssured.given()
                .get("/api/v1/invitations/ABCDE12345")
                .then()
                .statusCode(401);
    }
}
