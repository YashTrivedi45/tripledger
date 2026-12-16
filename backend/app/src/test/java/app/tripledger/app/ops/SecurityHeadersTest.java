package app.tripledger.app.ops;

import static io.restassured.RestAssured.given;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;

import app.tripledger.app.support.TestUsers;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.Test;

/** Phase 10 security review: response headers, and errors that do not leak internals. */
@QuarkusTest
class SecurityHeadersTest {

    @Test
    void apiResponsesCarryProtectiveHeaders() {
        TestUsers.register("Yash")
                .req()
                .get("/api/v1/me")
                .then()
                .statusCode(200)
                .header("X-Content-Type-Options", "nosniff")
                .header("X-Frame-Options", "DENY")
                .header("Referrer-Policy", "no-referrer")
                .header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
                .header("Cache-Control", "no-store");
    }

    @Test
    void errorsAreProblemsWithoutStackTraces() {
        given().contentType("application/json")
                .body("{ not json")
                .post("/api/v1/auth/login")
                .then()
                .statusCode(400)
                .contentType(containsString("problem+json"))
                .body(not(containsString("Exception")))
                .body(not(containsString("at app.tripledger")));
        given().get("/api/v1/groups").then().statusCode(401).body("status", equalTo(401));
    }
}
