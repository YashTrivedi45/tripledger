package app.tripledger.app.identity;

import static app.tripledger.app.finance.FinanceTestSupport.createFundGroup;
import static app.tripledger.app.finance.FinanceTestSupport.expense;
import static app.tripledger.app.finance.FinanceTestSupport.g;
import static app.tripledger.app.finance.FinanceTestSupport.join;
import static app.tripledger.app.finance.FinanceTestSupport.nets;
import static io.restassured.RestAssured.given;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;

import app.tripledger.app.support.TestUsers;
import com.mongodb.client.MongoClient;
import com.mongodb.client.model.Filters;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.bson.types.ObjectId;
import org.eclipse.microprofile.config.inject.ConfigProperty;
import org.junit.jupiter.api.Test;

/** Phase 10: deleting one's own account erases personal data and keeps the trip's records intact. */
@QuarkusTest
class AccountDeletionApiTest {

    @Inject
    MongoClient mongo;

    @ConfigProperty(name = "quarkus.mongodb.database")
    String database;

    @Test
    void personalDataGoesTripRecordsStay() {
        TestUsers.Session yash = TestUsers.register("Yash");
        TestUsers.Session ankit = TestUsers.register("Ankit");
        String group = createFundGroup(yash, "Pondicherry");
        String ankitId = join(yash, group, ankit);
        ankit.req()
                .body(Map.of("upiVpa", "ankit@okaxis", "phone", "+919812345678"))
                .patch("/api/v1/me")
                .then()
                .statusCode(200);
        ankit.req()
                .body(Map.of("expoPushToken", "ExponentPushToken[abcdefghijklmnop]", "platform", "android"))
                .put("/api/v1/me/devices/ankit-phone")
                .then()
                .statusCode(204);
        expense(yash, group, ankitId, "900", "Scooters");
        Map<String, BigDecimal> before = nets(yash, group);

        // Nothing stands in his way; a wrong password does nothing.
        ankit.req().get("/api/v1/me/deletion-check").then().statusCode(200).body("canDelete", equalTo(true));
        ankit.req()
                .body(Map.of("password", "wrong-password"))
                .post("/api/v1/me/delete")
                .then()
                .statusCode(400);
        ankit.req().get("/api/v1/me").then().statusCode(200);

        ankit.req()
                .body(Map.of("password", TestUsers.PASSWORD))
                .post("/api/v1/me/delete")
                .then()
                .statusCode(204);

        // Signed out everywhere: the old access token, the refresh token and the password no longer work.
        ankit.req().get("/api/v1/me").then().statusCode(401);
        ankit.req().get(g(group)).then().statusCode(404);
        given().contentType("application/json")
                .body(Map.of("refreshToken", ankit.refreshToken()))
                .post("/api/v1/auth/refresh")
                .then()
                .statusCode(401);
        given().contentType("application/json")
                .body(Map.of("email", ankit.email(), "password", TestUsers.PASSWORD))
                .post("/api/v1/auth/login")
                .then()
                .statusCode(401);

        // The email can be used again for a new account.
        TestUsers.register("Ankit again", ankit.email());

        // Personal data is gone from the database.
        var db = mongo.getDatabase(database);
        var user = db.getCollection("users")
                .find(Filters.eq("_id", new ObjectId(ankit.userId())))
                .first();
        assertThat(user.getString("status")).isEqualTo("DELETED");
        assertThat(user.getString("email")).endsWith("@deleted.invalid");
        assertThat(user.get("phone")).isNull();
        assertThat(user.get("upiVpa")).isNull();
        assertThat(user.getString("displayName")).isEqualTo("Deleted user");
        assertThat(db.getCollection("devices").countDocuments(Filters.eq("userId", new ObjectId(ankit.userId()))))
                .isZero();
        assertThat(db.getCollection("notifications").countDocuments(Filters.eq("userId", new ObjectId(ankit.userId()))))
                .isZero();

        // The trip is untouched: Ankit is still on it by name, with the same balance, now without an account.
        assertThat(nets(yash, group)).isEqualTo(before);
        yash.req()
                .get(g(group) + "/members")
                .then()
                .body("find { it.id == '" + ankitId + "' }.displayName", equalTo("Ankit"))
                .body("find { it.id == '" + ankitId + "' }.isPlaceholder", equalTo(true));
        yash.req()
                .get(g(group) + "/audit-logs?limit=200")
                .then()
                .body("items.action", hasItem("MEMBER_ACCOUNT_DELETED"));
        yash.req().get(g(group) + "/reconciliation").then().body("ok", equalTo(true));
    }

    @Test
    void theOnlyAdminAndTheFundHolderMustHandOverFirst() {
        TestUsers.Session yash = TestUsers.register("Yash");
        TestUsers.Session ankit = TestUsers.register("Ankit");
        String group = createFundGroup(yash, "Hampi");
        String ankitId = join(yash, group, ankit);

        List<String> blockers = yash.req()
                .get("/api/v1/me/deletion-check")
                .then()
                .body("canDelete", equalTo(false))
                .extract()
                .path("blockers");
        assertThat(blockers).hasSize(2);
        assertThat(blockers.get(0)).contains("only admin of \"Hampi\"");
        assertThat(blockers.get(1)).contains("hold the common fund of \"Hampi\"");
        yash.req()
                .body(Map.of("password", TestUsers.PASSWORD))
                .post("/api/v1/me/delete")
                .then()
                .statusCode(409)
                .body("reason", equalTo("account-in-use"))
                .body("blockers", hasSize(2));
        yash.req().get("/api/v1/me").then().statusCode(200); // nothing changed

        // Another admin removes the first blocker; the fund holder remains.
        yash.req()
                .body(Map.of("role", "ADMIN"))
                .patch(g(group) + "/members/" + ankitId)
                .then()
                .statusCode(200);
        yash.req().get("/api/v1/me/deletion-check").then().body("blockers", hasSize(1));
    }
}
